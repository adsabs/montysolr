#!/usr/bin/env python3
"""Run PIT 1.30.2 in independently checkpointed shards (Linux, Python 3.10+, JDK 21)."""

import argparse
from collections import Counter
from contextlib import contextmanager, suppress
import fcntl
from fnmatch import fnmatchcase
import hashlib
import json
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET


HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
MODULE = ROOT / 'montysolr'
FORMAT = 1
TERMINAL = {
    'KILLED',
    'SURVIVED',
    'NO_COVERAGE',
    'TIMED_OUT',
    'MEMORY_ERROR',
    'RUN_ERROR',
    'NON_VIABLE',
    'EQUIVALENT',
}
NO_MUTANTS = b'Skipping coverage and analysis as no mutations found'
TIMEOUT_RESOLUTION = 0.001
SOURCE_INPUTS = (
    ROOT / 'deploy/adsabs/server/solr',
    MODULE / 'src/main',
    MODULE / 'src/test',
)


def read_json(path):
    return json.loads(path.read_text(encoding='utf-8'))


def write_json(path, contents):
    path.write_text(
        json.dumps(contents, indent=2, sort_keys=True) + '\n', encoding='utf-8'
    )


@contextmanager
def campaign_lock(state):
    state.mkdir(parents=True, exist_ok=True)
    with (state / '.lock').open('a') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError as exc:
            raise ValueError(
                'This campaign is still locked by another runner or PIT attempt.'
            ) from exc
        yield lock.fileno()


def fingerprint(plan):
    runtime = plan['runtime']
    checked_paths = [
        *runtime['testClasspath'],
        *runtime['pitClasspath'],
        Path(runtime['jdk']) / 'release',
        ROOT / '.gitignore',
        *SOURCE_INPUTS,
    ]
    digest = hashlib.sha256(
        json.dumps(
            {k: v for k, v in plan.items() if k != 'fingerprint'}, sort_keys=True
        ).encode()
    )
    for path in dict.fromkeys(map(Path, checked_paths)):
        digest.update(os.fsencode(path) + b'\0')
        if path.is_dir():
            digest.update(b'd')
            files = sorted(
                f
                for f in path.rglob('*')
                if '__pycache__' not in f.parts and f.is_file()
            )
        elif path.is_file():
            digest.update(b'f')
            files = (path,)
        else:
            digest.update(b'm')  # A source set may have a missing resources directory.
            continue
        for file in files:
            digest.update(os.fsencode(file.relative_to(path)) + b'\0')
            contents = hashlib.sha256()
            with file.open('rb') as stream:
                for data in iter(lambda: stream.read(1024 * 1024), b''):
                    contents.update(data)
            digest.update(contents.digest())
    return digest.hexdigest()


def class_files(dirs):
    return {
        '.'.join(f.relative_to(d).with_suffix('').parts): f
        for d in map(Path, dirs)
        for f in d.rglob('*.class')
    }


def select(names, patterns):
    for pattern in patterns:
        if not any(fnmatchcase(name, pattern) for name in names):
            raise ValueError(f'No compiled classes match {pattern!r}')
    return sorted(
        name for name in names if any(fnmatchcase(name, pat) for pat in patterns)
    )


def chunks(weighted, limit):
    batch, size = [], 0
    for item, weight in weighted:
        if batch and size + weight > limit:
            yield batch
            batch, size = [], 0
        batch.append(item)
        size += weight
    if batch:
        yield batch


def method_weights(javap, name, path):
    # Use offsets as weights, not as exact mutation estimates. Keep overloads together:
    # PIT's --excludedMethods accepts method names, not JVM descriptors.
    bytecode = subprocess.check_output([javap, '-p', '-c', str(path)], encoding='utf-8')
    weights = Counter()
    method, end = None, 0
    for line in bytecode.splitlines():
        if (
            re.match(r'^  \S', line)
            and line.endswith(';')
            and ('(' in line or line == '  static {};')
        ):
            if method is not None:
                weights[method] += end
            method = (
                '<clinit>'
                if line == '  static {};'
                else line.split('(', 1)[0].split()[-1]
            )
            if method == name:
                method = '<init>'
            end = 1
        elif method is not None and (
            instruction := re.match(r'^\s+(\d+):\s+[a-z]', line)
        ):
            end = max(end, int(instruction[1]) + 1)
    if method is not None:
        weights[method] += end
    total = sum(weights.values())
    size = path.stat().st_size
    return [
        (method, max(1, size * count // total))
        for method, count in sorted(weights.items())
    ]


def make_shards(runtime, targets, limit):
    files = class_files(runtime['mainClasses'])
    javap = Path(runtime['jdk']) / 'bin/javap'
    ordinary, large = [], []
    for name in select(files, targets):
        size = files[name].stat().st_size
        (ordinary if size <= limit else large).append((name, size))
    scopes = [(batch, []) for batch in chunks(ordinary, limit)]
    for name, _ in large:
        weights = method_weights(javap, name, files[name])
        methods = dict(weights)
        for batch in list(chunks(weights, limit)) or [[]]:
            scopes.append(([name], sorted(methods.keys() - set(batch))))
    return [
        {'id': f'{number:04}', 'classes': classes, 'excludedMethods': excluded}
        for number, (classes, excluded) in enumerate(scopes, 1)
    ]


def validate_runtime(runtime, state):
    for key in ('testClasspath', 'mainClasses', 'sourceDirs'):
        for entry in runtime[key]:
            if ',' in entry:
                raise ValueError(f'PIT does not support commas in {key}: {entry}')
    for entry in (*runtime['testClasspath'], *runtime['pitClasspath']):
        if state.is_relative_to(Path(entry).resolve()):
            raise ValueError(
                f'--state must be outside fingerprinted classpath entries: {entry}'
            )


def prepare(state, options, changed=None):
    plan_file = state / 'plan.json'
    if plan_file.exists():
        raise ValueError(
            f'{plan_file} already exists; use run, or choose a new --state.'
        )
    if changed == {}:
        print('Skipping PIT: no added or modified production Java lines.')
        return False
    with tempfile.TemporaryDirectory(prefix='prepare-', dir=state) as directory:
        metadata = Path(directory) / 'classpath.json'
        subprocess.run(
            [
                str(ROOT / 'gradlew'),
                '--console=plain',
                '-I',
                str(HERE / 'classpath.init.gradle'),
                f'-PpitClasspathOutput={metadata}',
                ':montysolr:preparePitClasspath',
            ],
            cwd=ROOT,
            check=True,
        )
        runtime = read_json(metadata)
        validate_runtime(runtime, state)
        candidates = [
            name for name in class_files(runtime['testClasses']) if '$' not in name
        ]
        tests = select(candidates, options.test or ['*'])
        if changed is None:
            shards = make_shards(
                runtime, options.target or ['*'], options.shard_kib * 1024
            )
        else:
            from pr_scope import compile_filter

            tests = [test for test in tests if test not in options.exclude_test]
            packages = {path.rpartition('/')[0].replace('/', '.') for path in changed}
            classes = sorted(
                name
                for name in class_files(runtime['mainClasses'])
                if name.rpartition('.')[0] in packages
            )
            if not classes:
                print('Skipping PIT: no compiled classes for the changed Java sources.')
                return False
            shards = [
                {
                    'id': '0001',
                    'classes': classes,
                    'excludedMethods': [],
                    'changedLines': changed,
                }
            ]
        if not tests or not shards:
            raise ValueError(
                'Campaign must have at least one test candidate and target shard.'
            )
        draft = Path(directory) / 'plan.json'
        plan = {
            'format': FORMAT,
            'runtime': runtime,
            'threads': options.threads,
            'tests': tests,
            'shards': shards,
        }
        if changed is not None:
            plan['lineFilter'] = compile_filter(
                runtime, state / 'changed-lines', changed
            )
        plan['fingerprint'] = fingerprint(plan)
        write_json(draft, plan)
        draft.replace(plan_file)
    print(f'Prepared {len(shards)} shards in {state}. No mutations executed.')
    return True


def read_plan(state):
    plan = read_json(state / 'plan.json')
    if plan.get('format') != FORMAT:
        raise ValueError('Unsupported campaign format. Prepare a new campaign.')
    return plan


def report_counts(attempt, shard):
    xml = attempt / 'mutations.xml'
    if not xml.exists() and NO_MUTANTS in (attempt / 'pit.log').read_bytes():
        return Counter()
    root = ET.parse(xml).getroot()
    # PIT uses partial="true" for deliberately restricted analyses. Parse the
    # whole XML document to detect truncation, not that scope flag.
    if root.tag != 'mutations':
        raise ValueError(f'Not a PIT mutation report: {xml}')
    classes = set(shard['classes'])
    excluded = set(shard['excludedMethods'])
    counts = Counter()
    for mutation in root:
        status = mutation.get('status')
        if (
            mutation.tag != 'mutation'
            or status not in TERMINAL
            or mutation.findtext('mutatedClass') not in classes
            or mutation.findtext('mutatedMethod') in excluded
        ):
            raise ValueError(f'Invalid or out-of-shard mutation in {xml}')
        if (changed := shard.get('changedLines')) is not None:
            package = (
                mutation.findtext('mutatedClass').rpartition('.')[0].replace('.', '/')
            )
            source = mutation.findtext('sourceFile')
            source = f'{package}/{source}' if package else source
            line = int(mutation.findtext('lineNumber', '0'))
            if not any(
                first <= line <= last for first, last in changed.get(source, ())
            ):
                raise ValueError(
                    f'Mutation outside changed Java lines: {source}:{line} in {xml}'
                )
        counts[status] += 1
    return counts


def checkpoint_data(plan, shard, path):
    return {
        'campaign': plan['fingerprint'],
        'shard': shard,
        'counts': dict(report_counts(path, shard)),
    }


def checkpoint(state, plan, shard):
    path = state / 'completed' / shard['id']
    if path.exists():
        metadata = read_json(path / 'result.json')
        if metadata != checkpoint_data(plan, shard, path):
            raise ValueError(f'Checkpoint does not match the plan or report: {path}')
        return metadata['counts']
    return None


def status(state, plan):
    counts, completed, pending = Counter(), 0, []
    for shard in plan['shards']:
        result = checkpoint(state, plan, shard)
        if result is None:
            pending.append(shard)
        else:
            completed += 1
            counts.update(result)
    print(
        f'{completed}/{len(plan["shards"])} shards complete; {counts.total()} checkpointed mutants.'
    )
    for name, count in sorted(counts.items()):
        print(f'  {name}: {count}')
    if pending:
        shard = pending[0]
        print(f'Next shard {shard["id"]}: {", ".join(shard["classes"])}')


def pit_command(plan, shard, attempt):
    runtime = plan['runtime']
    java = str(Path(runtime['jdk']) / 'bin/java')
    args = [
        java,
        '-Dfile.encoding=UTF-8',
        f'-Dmontysolr.repo.root={ROOT}',
        '-cp',
        os.pathsep.join(runtime['pitClasspath']),
        'org.pitest.mutationtest.commandline.MutationCoverageReport',
        '--includeLaunchClasspath=false',
        '--classPath',
        ','.join(runtime['testClasspath']),
        '--mutableCodePaths',
        ','.join(runtime['mainClasses']),
        '--targetClasses',
        ','.join(shard['classes']),
        '--targetTests',
        ','.join(plan['tests']),
        '--sourceDirs',
        ','.join(runtime['sourceDirs']),
        '--reportDir',
        str(attempt),
        '--timestampedReports=false',
        '--outputFormats',
        'XML,HTML',
        '--mutators',
        'DEFAULTS',
        '--failWhenNoMutations=false',
        '--threads',
        str(plan['threads']),
        '--mutationUnitSize',
        '40',
        '--timeoutConst',
        '15000',
        '--jvmPath',
        java,
        '--jvmArgs',
        '-esa,-Xmx768m,-XX:ActiveProcessorCount=2,-Dtests.seed=71A96B07',
    ]
    if shard['excludedMethods']:
        args.extend(('--excludedMethods', ','.join(shard['excludedMethods'])))
    if 'lineFilter' in plan:
        args.insert(1, f'-Dmontysolr.pit.changedLines={plan["lineFilter"]}')
        args.extend(('--features', '+FCHANGEDLINES'))
    return args


def run_attempt(plan, shard, attempt, seconds, lock_fd):
    # Keep the timeout supervisor and PIT in a separate process group. The supervisor
    # inherits the lock, so even a SIGKILL of this runner cannot overlap a retry.
    if seconds < 2 * TIMEOUT_RESOLUTION:
        return 124
    grace = min(5, seconds / 2)
    proc = None
    try:
        with (attempt / 'pit.log').open('wb') as log:
            proc = subprocess.Popen(
                [
                    'timeout',
                    '--kill-after',
                    f'{grace:.3f}s',
                    f'{seconds - grace:.3f}s',
                    *pit_command(plan, shard, attempt),
                ],
                cwd=MODULE,
                stdout=log,
                stderr=subprocess.STDOUT,
                start_new_session=True,
                pass_fds=(lock_fd,),
            )
            return proc.wait()
    finally:
        if proc is not None:
            # Failed minions can outlive the driver; terminate remaining members of our group.
            with suppress(ProcessLookupError):
                os.killpg(proc.pid, signal.SIGKILL)
            proc.wait()


def check_inputs(plan):
    if fingerprint(plan) != plan['fingerprint']:
        raise ValueError(
            'Campaign inputs changed. Restore the original inputs or prepare a new --state.'
        )


def run(state, plan, options, lock_fd):
    deadline = time.monotonic() + options.seconds
    shards = [
        shard
        for shard in plan['shards']
        if options.shard is None or shard['id'] == options.shard
    ]
    if not shards:
        raise ValueError(f'Unknown shard {options.shard!r}; see {state / "plan.json"}.')
    validate_runtime(plan['runtime'], state)
    check_inputs(plan)
    (state / 'attempts').mkdir(exist_ok=True)
    (state / 'completed').mkdir(exist_ok=True)
    count = 0
    for shard in shards:
        if checkpoint(state, plan, shard) is not None:
            continue
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            return 124
        attempt = Path(
            tempfile.mkdtemp(prefix=shard['id'] + '-', dir=state / 'attempts')
        )
        print(f'Starting shard {shard["id"]}; log: {attempt / "pit.log"}', flush=True)
        rc = run_attempt(plan, shard, attempt, remaining, lock_fd)
        if rc:
            print(
                f'Shard {shard["id"]} not checkpointed (exit {rc}); retry with run.',
                file=sys.stderr,
            )
            return 128 - rc if rc < 0 else rc
        result = checkpoint_data(plan, shard, attempt)
        check_inputs(plan)
        write_json(attempt / 'result.json', result)
        attempt.rename(state / 'completed' / shard['id'])
        print(
            f'Checkpointed shard {shard["id"]}: {sum(result["counts"].values())} mutants.',
            flush=True,
        )
        count += 1
        if count == options.max_shards:
            break
    status(state, plan)
    return 0


def positive(arg):
    n = int(arg)
    if n < 1:
        raise argparse.ArgumentTypeError('must be a positive integer')
    return n


def interrupt(signum, _frame):
    raise KeyboardInterrupt(signum)


def main():
    parser = argparse.ArgumentParser(
        description=__doc__,
        epilog=(
            'prepare compiles tests and fixes the campaign inputs; it does not run tests or PIT. '
            'run attempts one pending shard by default. A failed or interrupted shard is retried '
            'from its beginning; completed reports are preserved. A SIGKILL can leave the '
            'bounded PIT attempt holding the campaign lock until its deadline. Do not clean '
            'or edit campaign inputs while using the same state directory. Shards each run '
            'their own coverage scan, and shard size is a weight, not a time estimate.'
        ),
    )
    parser.add_argument(
        '--state',
        type=Path,
        default=ROOT / 'build/pit-campaign',
        help='persistent campaign directory (default: build/pit-campaign in this worktree)',
    )
    sub = parser.add_subparsers(dest='command', required=True)
    plan = sub.add_parser(
        'prepare', help='compile inputs and write a shard plan without running PIT'
    )
    plan.add_argument(
        '--target',
        action='append',
        metavar='GLOB',
        help='production class glob; repeat as needed',
    )
    plan.add_argument(
        '--test',
        action='append',
        metavar='GLOB',
        help='test class glob; defaults to all repository tests',
    )
    plan.add_argument(
        '--shard-kib',
        type=positive,
        default=24,
        help='class-file weight per shard; large classes are split by method name (default: 24)',
    )
    plan.add_argument(
        '--threads', type=positive, default=6, help='PIT workers per shard (default: 6)'
    )
    sub.add_parser(
        'status', help='show completed checkpoints and the next pending shard'
    )
    execute = sub.add_parser('run', help='run a bounded number of pending shards')
    execute.add_argument(
        '--shard', metavar='ID', help='run only this shard from plan.json'
    )
    execute.add_argument(
        '--max-shards',
        type=positive,
        default=1,
        help='maximum new checkpoints (default: 1)',
    )
    execute.add_argument(
        '--seconds',
        type=positive,
        default=1800,
        help='wall-clock budget (default: 1800)',
    )
    pr = sub.add_parser(
        'pr', help='prepare and run PIT on changed production Java lines'
    )
    pr.add_argument('--base', required=True, help='base commit to compare with HEAD')
    pr.add_argument(
        '--threads', type=positive, default=2, help='PIT workers (default: 2)'
    )
    pr.add_argument(
        '--seconds', type=positive, default=1800, help='PIT wall-clock budget'
    )
    pr.add_argument(
        '--test',
        action='append',
        metavar='GLOB',
        help='test class glob; repeat as needed',
    )
    pr.add_argument('--exclude-test', action='append', default=[], metavar='CLASS')
    pr.set_defaults(shard=None, max_shards=1)
    options = parser.parse_args()
    state = options.state.resolve()
    signal.signal(signal.SIGTERM, interrupt)
    try:
        if any(state.is_relative_to(path) for path in SOURCE_INPUTS):
            raise ValueError(
                '--state must be outside the campaign source and fixture directories.'
            )
        if options.command == 'status':
            status(state, read_plan(state))
            return 0
        with campaign_lock(state) as lock_fd:
            if options.command == 'prepare':
                prepare(state, options)
                return 0
            if options.command == 'pr':
                from pr_scope import changed_lines

                changed = changed_lines(ROOT, options.base, 'montysolr/src/main/java')
                if not prepare(state, options, changed):
                    return 0
            return run(state, read_plan(state), options, lock_fd)
    except KeyboardInterrupt as exc:
        return 128 + (exc.args[0] if exc.args else signal.SIGINT)
    except (OSError, ValueError, ET.ParseError, subprocess.CalledProcessError) as exc:
        print(f'PIT campaign: {exc}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())

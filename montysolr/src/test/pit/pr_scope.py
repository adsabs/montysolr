"""Select PIT lines in the production Java tree of a checked-out PR merge."""

import os
from pathlib import Path
import re
import subprocess


HUNK = re.compile(rb'^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@', re.M)
FILTER = 'monty.solr.pit.ChangedLinesFilter'
GENERATED_WRAPPERS = {
    f'org/apache/lucene/queryparser/flexible/aqp/parser/{name}SyntaxParser.java'
    for name in ('ADS', 'ExtendedLuceneGrammar', 'StandardLuceneGrammar')
}


def changed_lines(repo, base, source_root):
    def git(*args):
        return subprocess.check_output(['git', *args], cwd=repo)

    base = (
        git('rev-parse', '--verify', '--end-of-options', f'{base}^{{commit}}')
        .strip()
        .decode()
    )
    diff = ('diff', '--no-ext-diff', '--no-textconv')
    java_sources = f':(glob){source_root}/**/*.java'
    if git(*diff, '--name-only', '-z', 'HEAD', '--', java_sources) or git(
        'ls-files', '--others', '-z', '--', java_sources
    ):
        raise ValueError(
            'Commit changes to production Java sources before selecting changed lines.'
        )
    entries = iter(
        git(
            *diff,
            '--raw',
            '--no-abbrev',
            '-z',
            '--find-renames',
            '--diff-filter=AMRT',
            base,
            'HEAD',
            '--',
            source_root,
        ).split(b'\0')[:-1]
    )
    scope = {}
    for entry in entries:
        old_mode, new_mode, old_blob, new_blob, status = entry[1:].split()
        path = os.fsdecode(next(entries))
        if status.startswith(b'R'):
            path = os.fsdecode(next(entries))
        source = Path(path)
        if (
            not source.is_relative_to(source_root)
            or source.suffix != '.java'
            or not new_mode.startswith(b'100')
        ):
            continue
        path = source.relative_to(source_root).as_posix()
        if path in GENERATED_WRAPPERS:
            continue
        if any(c in path for c in '\t\r\n'):
            raise ValueError(f'Unsupported Java source path: {path!r}')
        if old_mode.startswith(b'100'):
            patch = git(
                *diff,
                '--text',
                '--unified=0',
                '--inter-hunk-context=0',
                old_blob,
                new_blob,
                '--',
            )
            ranges = [
                (int(m[1]), int(m[1]) + size - 1)
                for m in HUNK.finditer(patch)
                if (size := int(m[2] or 1))
            ]
        else:
            lines = git('cat-file', 'blob', new_blob).splitlines()
            ranges = [(1, len(lines))] if lines else []
        if ranges:
            scope[path] = ranges
    return scope


def compile_filter(runtime, directory, scope):
    services = directory / 'META-INF/services'
    services.mkdir(parents=True, exist_ok=True)
    subprocess.run(
        [
            str(Path(runtime['jdk']) / 'bin/javac'),
            '-encoding',
            'UTF-8',
            '-cp',
            os.pathsep.join(runtime['pitClasspath']),
            '-d',
            str(directory),
            str(Path(__file__).with_name('ChangedLinesFilter.java')),
        ],
        check=True,
    )
    (services / 'org.pitest.mutationtest.build.MutationInterceptorFactory').write_text(
        FILTER + '\n', encoding='utf-8'
    )
    (directory / 'lines.tsv').write_text(
        ''.join(
            f'{path}\t{first}\t{last}\n'
            for path, ranges in sorted(scope.items())
            for first, last in ranges
        ),
        encoding='utf-8',
    )
    runtime['pitClasspath'].insert(0, str(directory))
    return str(directory / 'lines.tsv')

from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import unittest

from pr_scope import changed_lines


SOURCE = 'montysolr/src/main/java'
ORIGINAL = (
    'package sample;\nclass Range {\n    int one() { return 1; }\n'
    '    int spacer() { return 2; }\n    int three() { return 3; }\n}\n'
)


class ChangedLinesTest(unittest.TestCase):
    def setUp(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.repo = Path(directory.name)
        self.git('init', '-q')
        self.git('config', 'user.name', 'Test')
        self.git('config', 'user.email', 'test@example.com')
        self.git('config', 'core.hooksPath', str(self.repo / 'no-hooks'))
        self.write('sample/Range.java', ORIGINAL)
        self.write('sample/Deleted.java', 'package sample;\nclass Deleted {}\n')
        self.base = self.commit()

    def git(self, *args):
        return subprocess.check_output(['git', *args], cwd=self.repo, text=True).strip()

    def commit(self):
        self.git('add', '.')
        self.git('commit', '-qm', 'fixture', '--no-gpg-sign')
        return self.git('rev-parse', 'HEAD')

    def write(self, path, contents, root=SOURCE):
        file = self.repo / root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(contents, encoding='utf-8')

    def test_only_added_or_modified_java_lines_are_selected(self):
        self.write(
            'sample/Range.java',
            ORIGINAL.replace('return 1', 'return 10').replace('return 3', 'return 30'),
        )
        self.write('sample/Added.java', 'package sample;\nclass Added {}\n')
        self.write(
            'sample/RangeTest.java',
            'package sample;\nclass RangeTest {}\n',
            'montysolr/src/test/java',
        )
        self.write('Generated.g', 'grammar Generated;', 'montysolr/src/main/antlr')
        self.write(
            'org/apache/lucene/queryparser/flexible/aqp/parser/ADSSyntaxParser.java',
            'class ADSSyntaxParser { int get() { return 1; } }\n',
        )
        (self.repo / SOURCE / 'sample/Deleted.java').unlink()
        self.commit()
        self.assertEqual(
            changed_lines(self.repo, self.base, SOURCE),
            {
                'sample/Added.java': [(1, 2)],
                'sample/Range.java': [(3, 3), (5, 5)],
            },
        )

    def test_a_renamed_file_does_not_mutate_its_unchanged_lines(self):
        (self.repo / SOURCE / 'sample/Range.java').rename(
            self.repo / SOURCE / 'sample/Renamed.java'
        )
        self.write('sample/Renamed.java', ORIGINAL.replace('return 3', 'return 30'))
        self.commit()
        self.assertEqual(
            changed_lines(self.repo, self.base, SOURCE),
            {'sample/Renamed.java': [(5, 5)]},
        )

    def test_deletions_without_replacement_have_no_mutable_lines(self):
        self.write(
            'sample/Range.java',
            ORIGINAL.replace('    int spacer() { return 2; }\n', ''),
        )
        self.commit()
        self.assertEqual(changed_lines(self.repo, self.base, SOURCE), {})

    def test_uncommitted_source_cannot_change_the_line_mapping(self):
        self.write('sample/Range.java', '\n' + ORIGINAL)
        with self.assertRaisesRegex(ValueError, 'Commit changes'):
            changed_lines(self.repo, self.base, SOURCE)

    def test_untracked_java_cannot_enter_the_bytecode_scope(self):
        self.write('sample/Untracked.java', 'package sample;\nclass Untracked {}\n')
        with self.assertRaisesRegex(ValueError, 'Commit changes'):
            changed_lines(self.repo, self.base, SOURCE)

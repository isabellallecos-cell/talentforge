import tempfile
import unittest
from pathlib import Path

from check_junit_reports import Totals, check, collect, main

PREFIX = "com.talentforge.api.it."


def report(cases: str) -> str:
    return f'<?xml version="1.0" encoding="UTF-8"?>\n<testsuite name="s">{cases}</testsuite>\n'


PASSED = f'<testcase name="a" classname="{PREFIX}ConcurrentWritesIT"/>'
SKIPPED = f'<testcase name="b" classname="{PREFIX}SessionSecurityIT"><skipped/></testcase>'
FAILED = f'<testcase name="c" classname="{PREFIX}SessionSecurityIT"><failure message="x"/></testcase>'
ERRORED = f'<testcase name="d" classname="{PREFIX}SessionSecurityIT"><error message="x"/></testcase>'
OTHER = '<testcase name="e" classname="com.talentforge.api.auth.AuthFlowTest"><skipped/></testcase>'


class CheckJunitReportsTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self._tmp.name)

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def write(self, name: str, cases: str) -> None:
        (self.dir / f"TEST-{name}.xml").write_text(report(cases), encoding="utf-8")

    def test_counts_only_classes_with_the_prefix(self) -> None:
        self.write("one", PASSED + OTHER)
        self.write("two", SKIPPED + FAILED + ERRORED)
        self.assertEqual(collect(self.dir, PREFIX), Totals(ran=1, skipped=1, failed=2))

    def test_ignores_files_that_are_not_reports(self) -> None:
        (self.dir / "output.bin").write_text("not xml", encoding="utf-8")
        self.write("one", PASSED)
        self.assertEqual(collect(self.dir, PREFIX), Totals(ran=1))

    def test_all_passed_and_enough(self) -> None:
        self.assertEqual(check(Totals(ran=11), 11), [])

    def test_skipped_failed_and_too_few_are_reported(self) -> None:
        self.assertEqual(
            check(Totals(ran=3, skipped=1, failed=2), 11),
            ["1 test(s) were skipped", "2 test(s) failed", "only 3 test(s) passed, expected at least 11"],
        )

    def test_main_exit_codes(self) -> None:
        self.write("one", PASSED)
        self.assertEqual(main(["x", str(self.dir), PREFIX, "1"]), 0)
        self.assertEqual(main(["x", str(self.dir), PREFIX, "2"]), 1)
        self.assertEqual(main(["x", str(self.dir / "missing"), PREFIX, "1"]), 1)
        self.assertEqual(main(["x", str(self.dir), PREFIX, "many"]), 2)
        self.assertEqual(main(["x"]), 2)

    def test_a_skipped_run_fails(self) -> None:
        self.write("one", SKIPPED.replace("SessionSecurityIT", "ConcurrentWritesIT"))
        self.assertEqual(main(["x", str(self.dir), PREFIX, "0"]), 1)


if __name__ == "__main__":
    unittest.main()

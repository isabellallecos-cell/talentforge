"""Fail when a group of JUnit tests was skipped or did not run at all.

The PostgreSQL integration tests skip themselves when TALENTFORGE_IT_DB_URL is
missing, and a skipped test still leaves the Gradle build green. CI runs this
after the build so a typo in the database settings cannot silently turn the
integration tests off.

Usage:
    python scripts/check_junit_reports.py <results dir> <class prefix> <minimum tests>

Example:
    python scripts/check_junit_reports.py services/api/build/test-results/test com.talentforge.api.it. 11
"""

from __future__ import annotations

import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path


@dataclass
class Totals:
    ran: int = 0
    skipped: int = 0
    failed: int = 0


def collect(results_dir: Path, class_prefix: str) -> Totals:
    totals = Totals()
    for report in sorted(results_dir.glob("TEST-*.xml")):
        suite = ET.parse(report).getroot()
        for case in suite.iter("testcase"):
            if not case.get("classname", "").startswith(class_prefix):
                continue
            if case.find("skipped") is not None:
                totals.skipped += 1
            elif case.find("failure") is not None or case.find("error") is not None:
                totals.failed += 1
            else:
                totals.ran += 1
    return totals


def check(totals: Totals, minimum: int) -> list[str]:
    problems = []
    if totals.skipped:
        problems.append(f"{totals.skipped} test(s) were skipped")
    if totals.failed:
        problems.append(f"{totals.failed} test(s) failed")
    if totals.ran < minimum:
        problems.append(f"only {totals.ran} test(s) passed, expected at least {minimum}")
    return problems


def main(argv: list[str]) -> int:
    if len(argv) != 4:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    results_dir, class_prefix, minimum_text = Path(argv[1]), argv[2], argv[3]
    if not results_dir.is_dir():
        print(f"{results_dir}: no test results (did the tests run?)", file=sys.stderr)
        return 1
    try:
        minimum = int(minimum_text)
    except ValueError:
        print(f"minimum tests must be a number, got {minimum_text!r}", file=sys.stderr)
        return 2

    totals = collect(results_dir, class_prefix)
    problems = check(totals, minimum)
    summary = f"{class_prefix}*: {totals.ran} passed, {totals.skipped} skipped, {totals.failed} failed"
    if problems:
        print(f"{summary} — " + "; ".join(problems), file=sys.stderr)
        return 1
    print(summary)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))

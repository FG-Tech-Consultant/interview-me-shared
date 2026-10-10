#!/usr/bin/env python3
"""Summarise Gradle JUnit XML reports of a source tree.

    junit_summary.py <src-dir>

Walks <src-dir>/**/build/test-results/test/*.xml and prints per-module totals, the
grand total and every failing / erroring test as `module: Class > method`.
"""
import glob
import os
import sys
import xml.etree.ElementTree as ET


def main(root: str) -> int:
    per_module = {}
    failing = []
    for path in sorted(glob.glob(os.path.join(root, "**/build/test-results/test/*.xml"), recursive=True)):
        module = os.path.relpath(path, root).split(os.sep)[0]
        try:
            suite = ET.parse(path).getroot()
        except ET.ParseError as e:
            failing.append(f"{module}: <unparseable report {os.path.basename(path)}: {e}>")
            continue
        m = per_module.setdefault(module, {"tests": 0, "failures": 0, "errors": 0, "skipped": 0})
        for case in suite.iter("testcase"):
            m["tests"] += 1
            name = f"{case.get('classname')} > {case.get('name')}"
            if case.find("failure") is not None:
                m["failures"] += 1
                failing.append(f"{module}: {name} [failure]")
            elif case.find("error") is not None:
                m["errors"] += 1
                failing.append(f"{module}: {name} [error]")
            elif case.find("skipped") is not None:
                m["skipped"] += 1
    total = {"tests": 0, "failures": 0, "errors": 0, "skipped": 0}
    print("module               tests  failures  errors  skipped")
    for module, m in sorted(per_module.items()):
        print(f"{module:<20} {m['tests']:>5}  {m['failures']:>8}  {m['errors']:>6}  {m['skipped']:>7}")
        for k in total:
            total[k] += m[k]
    print(f"{'TOTAL':<20} {total['tests']:>5}  {total['failures']:>8}  {total['errors']:>6}  {total['skipped']:>7}")
    print(f"passed={total['tests'] - total['failures'] - total['errors'] - total['skipped']}")
    if failing:
        print("\nFAILING:")
        for f in failing:
            print("  " + f)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "."))

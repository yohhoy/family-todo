"""JUnit の結果（XML）を要約する。

    python3 scripts/junit_summary.py <XML のあるディレクトリ>...

スイートごとに「名前 件数 失敗数」を1行で出し、失敗したテストは名前とメッセージの最初の数行を出す。
失敗があれば終了コード 1。
"""

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

MAX_LINES = 6


def main(dirs: list[str]) -> int:
    failed_total = 0
    found = False
    for d in dirs:
        for path in sorted(Path(d).glob("*.xml")):
            root = ET.parse(path).getroot()
            suites = [root] if root.tag == "testsuite" else root.findall("testsuite")
            for suite in suites:
                found = True
                name = suite.get("name", path.stem).rsplit(".", 1)[-1]
                tests = int(suite.get("tests", 0))
                failures = int(suite.get("failures", 0)) + int(suite.get("errors", 0))
                skipped = int(suite.get("skipped", 0))
                note = f" skipped {skipped}" if skipped else ""
                print(f"  {'✗' if failures else '✓'} {name}: {tests}{note}" + (f" failed {failures}" if failures else ""))
                failed_total += failures
                for case in suite.findall("testcase"):
                    for bad in case.findall("failure") + case.findall("error"):
                        text = (bad.get("message") or bad.text or "").strip().splitlines()
                        print(f"      {case.get('name')}:")
                        for line in text[:MAX_LINES]:
                            print(f"        {line}")
    if not found:
        print("  結果の XML が見つかりません: " + ", ".join(dirs))
        return 1
    return 1 if failed_total else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

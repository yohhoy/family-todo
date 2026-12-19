"""test_lock.py のスリープ防止が途切れないことの確認（python3 scripts/test_lock_test.py）。

本物のロックと caffeinate は使わない。caffeinate は、渡されたコマンドをそのまま動かす偽物に置き換える
"""
import os
import pathlib
import subprocess
import sys
import tempfile
import time
import unittest

SCRIPTS = str(pathlib.Path(__file__).resolve().parent)
LINGER = 4
RUN = f"""
import sys
sys.path.insert(0, {SCRIPTS!r})
import test_lock
test_lock.LOCK, test_lock.LINGER_SECONDS = sys.argv[1], {LINGER}
sys.argv = ["test_lock.py"] + sys.argv[2:]
sys.exit(test_lock.main())
"""


class KeepAwakeTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        fake = pathlib.Path(tmp.name, "caffeinate")
        fake.write_text('#!/bin/sh\nshift\nexec "$@"\n')
        fake.chmod(0o755)
        self.lock = os.path.join(tmp.name, "lock")
        self.env = {**os.environ, "PATH": f"{tmp.name}:{os.environ['PATH']}", "PYTHONDONTWRITEBYTECODE": "1"}

    def start(self, *args):
        p = subprocess.Popen(
            [sys.executable, "-c", RUN, self.lock, *args], env=self.env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        )
        self.addCleanup(p.stdout.close)
        return p

    def awake(self, p):
        out = subprocess.run(["ps", "-axo", "command"], capture_output=True, text=True, check=True).stdout
        return any(line.endswith(f"keep-awake {p.pid} {LINGER}") for line in out.splitlines())

    def until(self, condition, seconds, what):
        end = time.monotonic() + seconds
        while not condition():
            self.assertLess(time.monotonic(), end, what)
            time.sleep(0.1)

    def test_covers_waiting_and_stays_after_the_end(self):
        first = self.start("--", "sleep", "4")
        self.until(lambda: self.awake(first), 3, "実行中に防止していない")
        second = self.start("--wait", "--", "true")
        self.until(lambda: self.awake(second), 3, "順番待ちの間に防止していない")
        self.assertIsNone(first.poll(), "順番待ちになる前に、前の処理が終わっている")

        first.wait()
        self.assertTrue(self.awake(first), "終わった直後に防止が切れた")
        ended = time.monotonic()
        second.stdout.read()  # 残した防止が出力をつかんでいると、ここで待たされる
        self.assertEqual(0, second.wait())
        self.assertLess(time.monotonic() - ended, 3.5, "呼び出し元が、残した防止に待たされた")
        self.assertTrue(self.awake(second), "終わった直後に防止が切れた")
        self.until(lambda: not self.awake(first) and not self.awake(second), LINGER + 6, "防止が残り続けている")

    def test_does_not_keep_awake_when_giving_up(self):
        first = self.start("--", "sleep", "2")
        self.until(lambda: self.awake(first), 3, "実行中に防止していない")
        second = self.start("--", "true")
        self.assertEqual(75, second.wait())
        self.assertFalse(self.awake(second))
        first.wait()


if __name__ == "__main__":
    unittest.main()

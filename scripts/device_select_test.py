"""テストが実機を勝手に使わないことの確認（python3 scripts/device_select_test.py）。

本物の adb とエミュレータは使わない。偽の Android SDK を作り、lib.sh の ensure_emulator だけを動かす
"""
import os
import pathlib
import subprocess
import tempfile
import unittest

LIB = pathlib.Path(__file__).resolve().parent / "lib.sh"
PHONE = "PHONE123"

# 端末の一覧はファイルに置く。get-state と getprop は ANDROID_SERIAL の端末について答える
FAKE_ADB = """#!/bin/sh
echo "${ANDROID_SERIAL:-none} $*" >>"$FAKE/calls"
case "$1" in
  devices) echo "List of devices attached"; cat "$FAKE/devices" ;;
  get-state) awk -v s="$ANDROID_SERIAL" '$1 == s { print $2 }' "$FAKE/devices" ;;
  shell) echo 1 ;;
  emu) grep -v "^$ANDROID_SERIAL" "$FAKE/devices" >"$FAKE/left"; mv "$FAKE/left" "$FAKE/devices" ;;
esac
"""
FAKE_EMULATOR = """#!/bin/sh
printf 'emulator-5554\\tdevice\\n' >>"$FAKE/devices"
"""


class DeviceSelectTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = pathlib.Path(tmp.name)
        for name, body in (("platform-tools/adb", FAKE_ADB), ("emulator/emulator", FAKE_EMULATOR)):
            path = self.dir / name
            path.parent.mkdir()
            path.write_text(body)
            path.chmod(0o755)

    def select(self, *devices, then="", **env):
        """つながっている端末を決めて ensure_emulator を動かし、(終了コード, 選んだ端末, 起動したか) を返す"""
        (self.dir / "devices").write_text("".join(f"{d}\tdevice\n" for d in devices))
        tmp = str(self.dir)
        base = {k: v for k, v in os.environ.items() if k != "ANDROID_SERIAL" and not k.startswith("FAMILY_TODO_")}
        script = (
            f'set -euo pipefail; source "{LIB}"; ensure_emulator >&2; '
            f'echo "$ANDROID_SERIAL ${{FAMILY_TODO_BOOTED_AVD:-0}}"; {then}'
        )
        p = subprocess.run(
            ["bash", "-c", script], capture_output=True, text=True, timeout=60,
            env={**base, "ANDROID_HOME": tmp, "FAKE": tmp, "TMPDIR": tmp, **env},
        )
        return (p.returncode, *(p.stdout.split() or ["", ""]))

    def test_phone_only_boots_an_emulator(self):
        self.assertEqual((0, "emulator-5554", "1"), self.select(PHONE))

    def test_emulator_is_chosen_over_the_phone(self):
        self.assertEqual((0, "emulator-5556", "0"), self.select(PHONE, "emulator-5556"))

    def test_inherited_android_serial_does_not_select_the_phone(self):
        self.assertEqual((0, "emulator-5556", "0"), self.select(PHONE, "emulator-5556", ANDROID_SERIAL=PHONE))

    def test_phone_is_used_only_when_named(self):
        self.assertEqual((0, PHONE, "0"), self.select(PHONE, "emulator-5556", FAMILY_TODO_DEVICE=PHONE))

    def test_missing_named_device_fails(self):
        self.assertEqual((1, "", ""), self.select("emulator-5556", FAMILY_TODO_DEVICE=PHONE))

    def test_second_call_keeps_the_booted_emulator_and_stop_leaves_the_phone(self):
        self.assertEqual((0, "emulator-5554", "1"), self.select(PHONE, then="ensure_emulator; stop_booted_emulator"))
        self.assertEqual(f"{PHONE}\tdevice\n", (self.dir / "devices").read_text())
        self.assertNotIn(PHONE, (self.dir / "calls").read_text())


if __name__ == "__main__":
    unittest.main()

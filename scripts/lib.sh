# scripts/ の共通部分。source して使う。
#   - JDK と Android SDK の場所の既定値（Android Studio 同梱の JDK、~/Library/Android/sdk）
#   - JUnit の結果（XML）の要約
#   - Android エミュレータの起動と停止
#   - エミュレータを使うスクリプトを、同時に1つだけ動かすロック

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export PATH="$JAVA_HOME/bin:$PATH"  # Firebase エミュレータも Java を使う
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ADB="$ANDROID_HOME/platform-tools/adb"
AVD="${FAMILY_TODO_AVD:-familytodo_api37}"
LOG_DIR="${TMPDIR:-/tmp}/family-todo-check"
mkdir -p "$LOG_DIR"

# エミュレータを使うスクリプトの先頭で呼ぶ: with_test_lock <--wait か空> "$0" <引数...>
# ロックを取ってスクリプト自身を動かし直す。すでにロックの中なら何もしない（scripts/test_lock.py）
with_test_lock() {
  [ -z "${FAMILY_TODO_TEST_LOCK:-}" ] || return 0
  local wait=$1; shift
  exec python3 "$ROOT/scripts/test_lock.py" $wait -- "$@"
}

listening() { nc -z 127.0.0.1 "$1" >/dev/null 2>&1; }

# 直前に止めた Firebase エミュレータ（別のテストが起動したもの）が、ポートを放すまで待つ
wait_firebase_emulators_gone() {
  for _ in $(seq 1 30); do
    pgrep -f 'cloud-firestore-emulator|firebase emulators' >/dev/null || return 0
    sleep 1
  done
}

# JUnit の XML がある場所を受け取り、スイートごとの件数と、失敗したテストの最初の数行を出す
junit_summary() { python3 "$ROOT/scripts/junit_summary.py" "$@"; }

device_connected() { [ "$("$ADB" get-state 2>/dev/null)" = "device" ]; }

# 端末がつながっていなければ、エミュレータを画面なしで起動して起動完了を待つ。
# 起動したときは FAMILY_TODO_BOOTED_AVD=1 にする（stop_booted_emulator が止める）
ensure_emulator() {
  device_connected && return 0
  echo "Android エミュレータ $AVD を起動します"
  nohup "$ANDROID_HOME/emulator/emulator" -avd "$AVD" -no-window -no-audio -no-boot-anim -no-snapshot-save \
    >"$LOG_DIR/emulator.log" 2>&1 &
  export FAMILY_TODO_BOOTED_AVD=1
  "$ADB" wait-for-device
  for _ in $(seq 1 120); do
    [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && return 0
    sleep 2
  done
  echo "エミュレータが起動しません（$LOG_DIR/emulator.log）" >&2
  return 1
}

# ensure_emulator が起動したエミュレータだけを止める
stop_booted_emulator() {
  if [ "${FAMILY_TODO_BOOTED_AVD:-}" = 1 ]; then
    "$ADB" emu kill >/dev/null 2>&1 || true
    # 止まりきるまで待つ（すぐ次のエミュレータを起動しても重ならないように）
    for _ in $(seq 1 30); do device_connected || break; sleep 1; done
    unset FAMILY_TODO_BOOTED_AVD
  fi
}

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
# エミュレータの描画。画面なしで起動すると、既定（auto）では CPU で描き、E2E が約1.5倍かかるので、Mac の GPU を使う。
# 描画の違いが原因かを調べるときは、FAMILY_TODO_GPU=auto で CPU の描画に戻す
GPU="${FAMILY_TODO_GPU:-host}"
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

# full と all は自分で Firebase エミュレータを起動するので、8080 番（Firestore）が空いているかを先に調べる。
# 直前に止めたエミュレータがポートを放すところかもしれないので、数秒だけ待つ。
# 動かしたままのエミュレータは待っても空かないので、wait_firebase_emulators_gone（最長30秒）は使わない
require_firestore_port_free() {
  for _ in $(seq 1 5); do listening 8080 || return 0; sleep 1; done
  listening 8080 || return 0
  local pid
  pid=$(lsof -nP -t -iTCP:8080 -sTCP:LISTEN 2>/dev/null | head -1)
  {
    echo "Error: 8080 番が使用中なので、Firebase エミュレータを使うテストを始められません"
    if [ -n "$pid" ]; then echo "  使用中: PID $pid $(ps -o command= -p "$pid" | cut -c1-200)"; fi
    echo "  対処: 動作確認用のエミュレータなら、使い終わってから止めて流し直す（TODO を残すなら、先に firebase emulators:export で書き出す）"
    echo "        8080 番を使わない確認だけなら scripts/check.sh（quick）。e2e は動いているエミュレータを使い回す（中の TODO は消える）"
  } >&2
  return 1
}

# JUnit の XML がある場所を受け取り、スイートごとの件数と、失敗したテストの最初の数行を出す
junit_summary() { python3 "$ROOT/scripts/junit_summary.py" "$@"; }

# 使う端末（ANDROID_SERIAL。adb と Gradle の両方が見る）とつながっているか
device_connected() { [ -n "${ANDROID_SERIAL:-}" ] && [ "$("$ADB" get-state 2>/dev/null)" = "device" ]; }

# つながっているエミュレータのうち最初の1台。実機は数えない
running_emulator() { "$ADB" devices 2>/dev/null | awk '$1 ~ /^emulator-/ && $2 == "device" && !n++ { print $1 }'; }

# テストに使う端末を1台に決めて ANDROID_SERIAL に入れる。テストはアプリのデータを消すので、
# 実機は FAMILY_TODO_DEVICE=<シリアル番号> で指定したときだけ使う（もとの ANDROID_SERIAL は見ない）。
# エミュレータが動いていなければ、画面なしで起動して起動完了を待つ。
# 起動したときは FAMILY_TODO_BOOTED_AVD=1 にする（stop_booted_emulator が止める）
ensure_emulator() {
  # 自分で起動したあとの2回目の呼び出し（e2e.sh は自分自身を動かし直す）
  if [ "${FAMILY_TODO_BOOTED_AVD:-}" = 1 ] && device_connected; then return 0; fi
  unset ANDROID_SERIAL
  if [ -n "${FAMILY_TODO_DEVICE:-}" ]; then
    export ANDROID_SERIAL="$FAMILY_TODO_DEVICE"
    device_connected || { echo "Error: FAMILY_TODO_DEVICE の端末 $FAMILY_TODO_DEVICE がつながっていません" >&2; return 1; }
    echo "指定された端末 $ANDROID_SERIAL を使います（アプリのデータは消えます）"
    return 0
  fi
  local serial
  serial=$(running_emulator)
  if [ -n "$serial" ]; then export ANDROID_SERIAL="$serial"; return 0; fi
  echo "Android エミュレータ $AVD を起動します"
  nohup "$ANDROID_HOME/emulator/emulator" -avd "$AVD" -no-window -no-audio -no-boot-anim -no-snapshot-save -gpu "$GPU" \
    >"$LOG_DIR/emulator.log" 2>&1 &
  export FAMILY_TODO_BOOTED_AVD=1
  for _ in $(seq 1 120); do
    serial=$(running_emulator)
    if [ -n "$serial" ]; then
      export ANDROID_SERIAL="$serial"
      [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && return 0
    fi
    sleep 2
  done
  echo "エミュレータが起動しません（$LOG_DIR/emulator.log）" >&2
  return 1
}

# ensure_emulator が起動したエミュレータだけを止める
stop_booted_emulator() {
  if [ "${FAMILY_TODO_BOOTED_AVD:-}" = 1 ] && [ -n "${ANDROID_SERIAL:-}" ]; then
    "$ADB" emu kill >/dev/null 2>&1 || true
    # 止まりきるまで待つ（すぐ次のエミュレータを起動しても重ならないように）
    for _ in $(seq 1 30); do device_connected || break; sleep 1; done
    unset FAMILY_TODO_BOOTED_AVD ANDROID_SERIAL
  fi
}

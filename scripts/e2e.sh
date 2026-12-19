#!/usr/bin/env bash
# E2E テスト: Firebase エミュレータと Worker を手元で動かし、Android エミュレータ（API 37）で
# android/app/src/androidTest のテストを実行する。本番の Firebase と Cloudflare には一切つながない。
#
#   scripts/e2e.sh                 # すべて
#   scripts/e2e.sh -Pandroid.testInstrumentationRunnerArguments.class=jp.yoh.android.familytodo.e2e.FamilyTodoE2ETest#todoLifecycle
#                                  # 1件だけ（gradle に渡す追加の引数）
#
# - 別のテストがエミュレータを使っていれば 75 で終わる。先頭の引数に --wait を付けると、空くまで待つ
# - テストが20分で終わらなければ失敗にする（$FAMILY_TODO_E2E_TIMEOUT で変えられる）
# - 実機がつながっていても使わない。使うのは FAMILY_TODO_DEVICE=<シリアル番号> で指定したときだけ
#   （テストのたびにアプリのデータを消し、終わるとアプリも消えることがある）
# - エミュレータが動いていなければ、エミュレータ（$FAMILY_TODO_AVD、既定 familytodo_api37）を画面なしで起動し、
#   終わったら止める。すでに起動していたものはそのまま残す
# - すでに `npm run emulators`（firebase/）や `npm run dev:emulator`（worker/）を動かしていれば、それを使う
# - 注意: テストのたびにエミュレータの Firestore と Auth の中身を消す
set -euo pipefail
source "$(dirname "$0")/lib.sh"

WAIT=""
if [ "${1:-}" = --wait ]; then WAIT=--wait; shift; fi
with_test_lock "$WAIT" "$0" "$@"

# Firestore エミュレータが動いていなければ、emulators:exec の中でこのスクリプトをもう一度動かす（終われば止まる）。
# エミュレータを起動したことは FAMILY_TODO_BOOTED_AVD で中の実行に伝わり、そちらが止める
if ! listening 8080; then
  ensure_emulator
  wait_firebase_emulators_gone
  echo "Firebase エミュレータを起動します"
  cd "$ROOT/firebase"
  exec ./node_modules/.bin/firebase emulators:exec --only firestore,auth --project demo-family-todo \
    "$(printf '%q ' "$ROOT/scripts/e2e.sh" "$@")"
fi

WORKER_PID=""
cleanup() {
  [ -n "$WORKER_PID" ] && kill "$WORKER_PID" 2>/dev/null || true
  # テストが途中で落ちても、端末を待機状態のまま残さない（WidgetPlace の awaitDrawingFinished）
  "$ADB" shell cmd deviceidle unforce >/dev/null 2>&1 || true
  stop_booted_emulator
}
trap cleanup EXIT

ensure_emulator

if ! listening 8787; then
  echo "Worker を起動します"
  (cd "$ROOT/worker" && exec npm run -s dev:emulator >"$LOG_DIR/e2e-worker.log" 2>&1) &
  WORKER_PID=$!
  for _ in $(seq 1 60); do listening 8787 && break; sleep 1; done
  listening 8787 || { echo "Worker が起動しません（$LOG_DIR/e2e-worker.log）" >&2; exit 1; }
fi

for port in 8080 9099 8787; do "$ADB" reverse "tcp:$port" "tcp:$port" >/dev/null; done

cd "$ROOT/android"
LIMIT="${FAMILY_TODO_E2E_TIMEOUT:-20m}"
status=0
timeout --foreground "$LIMIT" ./gradlew connectedDebugAndroidTest \
  -Pfamilytodo.useFirebaseEmulators=true \
  -Pfamilytodo.workerBaseUrl=http://127.0.0.1:8787 \
  "$@" || status=$?
if [ $status -eq 124 ]; then
  echo "Error: E2E が $LIMIT で終わらないので止めました。端末の状態、$LOG_DIR/e2e-worker.log、Mac のスリープ（pmset -g log）を調べる" >&2
fi
exit $status

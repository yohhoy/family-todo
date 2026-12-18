#!/usr/bin/env bash
# E2E テスト: Firebase エミュレータと Worker を手元で動かし、接続中の Android 端末（API 37 のエミュレータ）で
# android/app/src/androidTest のテストを実行する。本番の Firebase と Cloudflare には一切つながない。
#
#   scripts/e2e.sh                 # すべて
#   scripts/e2e.sh -Pandroid.testInstrumentationRunnerArguments.class=jp.yoh.android.familytodo.e2e.FamilyTodoE2ETest#todoLifecycle
#                                  # 1件だけ（gradle に渡す追加の引数）
#
# すでに `npm run emulators`（firebase/）や `npm run dev:emulator`（worker/）を動かしていれば、それを使う。
# 注意: テストのたびにエミュレータの Firestore と Auth の中身を消す。
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export PATH="$JAVA_HOME/bin:$PATH"  # Firebase エミュレータも Java を使う
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ADB="$ANDROID_HOME/platform-tools/adb"

listening() { nc -z 127.0.0.1 "$1" >/dev/null 2>&1; }

# Firestore エミュレータが動いていなければ、emulators:exec の中でこのスクリプトをもう一度動かす（終われば止まる）
if ! listening 8080; then
  echo "Firebase エミュレータを起動します"
  cd "$ROOT/firebase"
  exec ./node_modules/.bin/firebase emulators:exec --only firestore,auth --project demo-family-todo \
    "$(printf '%q ' "$ROOT/scripts/e2e.sh" "$@")"
fi

"$ADB" get-state >/dev/null || { echo "Android 端末（エミュレータ）が接続されていません" >&2; exit 1; }

WORKER_PID=""
cleanup() { [ -n "$WORKER_PID" ] && kill "$WORKER_PID" 2>/dev/null || true; }
trap cleanup EXIT

if ! listening 8787; then
  echo "Worker を起動します"
  (cd "$ROOT/worker" && exec npm run -s dev:emulator >"${TMPDIR:-/tmp}/family-todo-e2e-worker.log" 2>&1) &
  WORKER_PID=$!
  for _ in $(seq 1 60); do listening 8787 && break; sleep 1; done
  listening 8787 || { echo "Worker が起動しません（${TMPDIR:-/tmp}/family-todo-e2e-worker.log）" >&2; exit 1; }
fi

for port in 8080 9099 8787; do "$ADB" reverse "tcp:$port" "tcp:$port" >/dev/null; done

cd "$ROOT/android"
./gradlew connectedDebugAndroidTest \
  -Pfamilytodo.useFirebaseEmulators=true \
  -Pfamilytodo.workerBaseUrl=http://127.0.0.1:8787 \
  "$@"

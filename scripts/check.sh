#!/usr/bin/env bash
# テストをまとめて流し、結果を要約して出す。詳しいログは $TMPDIR/family-todo-check/ に残る。
#
#   scripts/check.sh            # quick: Android 単体と lint、Worker の型検査と ESLint と単体
#   scripts/check.sh full       # quick に加えて、Worker の結合テストと Firestore ルールのテスト（Firebase エミュレータ）
#   scripts/check.sh e2e        # E2E（scripts/e2e.sh。エミュレータが無ければ起動し、終われば止める）
#   scripts/check.sh all        # full と e2e
#   scripts/check.sh all --wait # 別のセッションがエミュレータを使っていたら、空くまで待つ（付けなければ 75 で終わる）
#
# full と all は、8080 番が使用中（動作確認用の Firebase エミュレータなど）なら、何もせずに失敗で終わる。
#
# どの段階を流すかの目安は CLAUDE.md の「確かめ方」。
set -uo pipefail
source "$(dirname "$0")/lib.sh"

WAIT=""
LEVEL=""
for arg in "$@"; do
  case "$arg" in
    --wait) WAIT=--wait ;;
    *) LEVEL="$arg" ;;
  esac
done
LEVEL="${LEVEL:-quick}"
# quick はエミュレータを使わないので、ほかのテストと同時に流せる
case "$LEVEL" in full|e2e|all) with_test_lock "$WAIT" "$0" "$LEVEL" ;; esac
# 動かしたままのエミュレータがあると途中で失敗するので、時間のかかる段階の前に止める
case "$LEVEL" in full|all) require_firestore_port_free || exit 1 ;; esac
FAILED=()

# run <名前> <コマンド...>: ログに出力し、失敗したら FAILED に積む
run() {
  local name=$1; shift
  local log="$LOG_DIR/$name.log"
  echo "▶ $name"
  if "$@" >"$log" 2>&1; then return 0; fi
  FAILED+=("$name")
  return 1
}

# ビルドやコマンド自体の失敗（テスト結果が無いとき）に、ログから要点だけ出す
show_errors() {
  grep -E '^e: |error:|FAILED|What went wrong|Error:|✗|×' "$1" | head -20 | sed 's/^/    /'
  echo "    （全文: $1）"
}

vitest_summary() {
  local log=$1
  grep -E '^\s+(Test Files|Tests)\s' "$log" | sed 's/^ */  /'
  grep -E ' (×|FAIL) ' "$log" | head -20 | sed 's/^/    /'
}

android_unit() {
  run android-unit bash -c "cd '$ROOT/android' && ./gradlew -q testDebugUnitTest lintDebug"
  local ok=$?
  if [ -d "$ROOT/android/app/build/test-results/testDebugUnitTest" ]; then
    junit_summary "$ROOT/android/app/build/test-results/testDebugUnitTest" || ok=1
  fi
  [ $ok -eq 0 ] || show_errors "$LOG_DIR/android-unit.log"
}

worker_unit() {
  run worker-unit bash -c "cd '$ROOT/worker' && npm run -s typecheck && npm run -s lint && npm test"
  local ok=$?
  vitest_summary "$LOG_DIR/worker-unit.log"
  [ $ok -eq 0 ] || show_errors "$LOG_DIR/worker-unit.log"
}

worker_emulator() {
  run worker-emulator bash -c "cd '$ROOT/worker' && npm run -s test:emulator"
  local ok=$?
  vitest_summary "$LOG_DIR/worker-emulator.log"
  [ $ok -eq 0 ] || show_errors "$LOG_DIR/worker-emulator.log"
}

firebase_rules() {
  run firebase-rules bash -c "cd '$ROOT/firebase' && npm test"
  local ok=$?
  vitest_summary "$LOG_DIR/firebase-rules.log"
  [ $ok -eq 0 ] || show_errors "$LOG_DIR/firebase-rules.log"
}

e2e() {
  run e2e "$ROOT/scripts/e2e.sh"
  local ok=$?
  local results="$ROOT/android/app/build/outputs/androidTest-results/connected/debug"
  if [ -d "$results" ]; then junit_summary "$results" || ok=1; fi
  [ $ok -eq 0 ] || show_errors "$LOG_DIR/e2e.log"
}

case "$LEVEL" in
  quick) android_unit; worker_unit ;;
  full) android_unit; worker_unit; worker_emulator; firebase_rules ;;
  e2e) e2e ;;
  all) android_unit; worker_unit; worker_emulator; firebase_rules; e2e ;;
  *) echo "使い方: scripts/check.sh [quick|full|e2e|all] [--wait]" >&2; exit 2 ;;
esac

if [ ${#FAILED[@]} -eq 0 ]; then
  echo "すべて通りました（${LEVEL}）"
else
  echo "失敗: ${FAILED[*]}"
  exit 1
fi

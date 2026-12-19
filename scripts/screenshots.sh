#!/usr/bin/env bash
# 人が目視で確かめるためのスクリーンショットを撮る（ScreenshotTour）。
# E2E と同じく、手元の Firebase エミュレータと Worker を相手に、デモ用のデータを入れて主な画面を順に撮る。
#
#   scripts/screenshots.sh              # ~/Downloads/family-todo-screenshots-<日時>/ に出す
#   scripts/screenshots.sh <出力先>
#   scripts/screenshots.sh --wait [出力先]  # 別のテストがエミュレータを使っていたら、空くまで待つ
#
# ウィジェットは、テストの中の置き場に出して撮る。ランチャーでの配置と見え方は手動で確かめる（docs/test-plan.md の手動チェックリスト）。
set -euo pipefail
source "$(dirname "$0")/lib.sh"

WAIT=""
if [ "${1:-}" = --wait ]; then WAIT=--wait; shift; fi
with_test_lock "$WAIT" "$0" "$@"

OUT="${1:-$HOME/Downloads/family-todo-screenshots-$(date +%Y%m%d-%H%M)}"
PULLED="$ROOT/android/app/build/outputs/connected_android_test_additional_output"
rm -rf "$PULLED"

"$ROOT/scripts/e2e.sh" \
  -Pandroid.testInstrumentationRunnerArguments.class=jp.yoh.android.familytodo.screenshots.ScreenshotTour \
  -Pandroid.testInstrumentationRunnerArguments.screenshots=true \
  -Pandroid.testInstrumentationRunnerArguments.useTestStorageService=true \
  >"$LOG_DIR/screenshots.log" 2>&1 || { tail -30 "$LOG_DIR/screenshots.log"; exit 1; }

mkdir -p "$OUT"
find "$PULLED" -path '*screenshots/*.png' -exec cp {} "$OUT/" \;
count=$(find "$OUT" -name '*.png' | wc -l | tr -d ' ')
[ "$count" -gt 0 ] || { echo "スクリーンショットが回収できませんでした（$LOG_DIR/screenshots.log）" >&2; exit 1; }
echo "$count 枚を $OUT に保存しました"

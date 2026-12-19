#!/usr/bin/env bash
# 同期のランダム試験（RandomSyncTest）: 実物の TodoRepository・SyncEngine・NotifyWorker・Firestore SDK に、
# オフラインや家族の変更を混ぜたランダムな操作の列を流し、端末内とサーバーが食い違わないかを見る。画面は通さない。
#
#   scripts/monkey.sh                  # 種を20通り、毎回変えて流す（5〜6分）
#   scripts/monkey.sh 4-23             # 種を指定する（4,12,30 のようにも書ける）
#   scripts/monkey.sh 12 60            # 2つ目は1つの種あたりの手数（既定 40）
#   scripts/monkey.sh --wait [種] [手数]  # 別のテストがエミュレータを使っていたら、空くまで待つ
#
# このブランチ（test/random-sync）だけに置き、main には入れない。同期の処理を大きく変えたときに、main へ rebase して流す。
# - 見つける力は弱い。既知の不具合を戻した状態でも、23通りで1回しか出なかった。40通り以上流す
# - 種を固定しても、通信や WorkManager のタイミングで結果は変わりうる
# - 失敗したら、まず試験側の誤りかを確かめる。不具合なら、順番を固定した小さなテストにして main に入れる
# - 対象外: 画面、カテゴリ、割当者、期限日、並べ替えの操作
set -euo pipefail
source "$(dirname "$0")/lib.sh"

WAIT=""
if [ "${1:-}" = --wait ]; then WAIT=--wait; shift; fi
if [ $# -eq 0 ]; then start=$((RANDOM * 100)); set -- "$start-$((start + 19))"; fi
with_test_lock "$WAIT" "$0" "$@"

SEEDS=$1
STEPS=${2:-40}
if [[ $SEEDS =~ ^([0-9]+)-([0-9]+)$ ]]; then SEEDS=$(seq -s, "${BASH_REMATCH[1]}" "${BASH_REMATCH[2]}"); fi
SEEDS=${SEEDS%,}
[[ $SEEDS =~ ^[0-9]+(,[0-9]+)*$ && $STEPS =~ ^[0-9]+$ ]] || { echo "使い方: scripts/monkey.sh [--wait] [種] [手数]" >&2; exit 2; }

RESULTS="$ROOT/android/app/build/outputs/androidTest-results/connected/debug"
LOG="$LOG_DIR/monkey.log"
rm -rf "$RESULTS"
echo "種 ${SEEDS}、各 ${STEPS} 手"
ARG=-Pandroid.testInstrumentationRunnerArguments
status=0
"$ROOT/scripts/e2e.sh" "$ARG.class=jp.yoh.android.familytodo.sync.RandomSyncTest" \
  "$ARG.randomSeeds=$SEEDS" "$ARG.randomSteps=$STEPS" >"$LOG" 2>&1 || status=$?

# 途中で落ちて一部の種しか流れていないのに、成功に見えないようにする
expected=$(tr ',' '\n' <<<"$SEEDS" | wc -l | tr -d ' ')
lines=$(grep -rhoE '[IE] RandomSync: .*' "$RESULTS" --include='logcat*' 2>/dev/null || true)
ok=$(grep -c 'seed=.* OK (' <<<"$lines" || true)
echo "成功 $ok / $expected"
if [ $status -ne 0 ] || [ "$ok" -ne "$expected" ]; then
  grep '^E ' <<<"$lines" | sed 's/^E RandomSync: /  /' || true
  echo "失敗（全文: ${LOG}、端末のログ: ${RESULTS}）"
  exit 1
fi

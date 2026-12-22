#!/usr/bin/env bash
# 家族TODOアプリ: 本番の Cloudflare Worker を確かめる（読み取りだけ）
#
# 使い方（worker/ で npm install と npx wrangler login を済ませてから）:
#   scripts/check_server_worker.sh https://family-todo-workers.<サブドメイン>.workers.dev
#
# - 公開もシークレットの登録もしない。シークレットは名前だけを見て、中身は表示しない（Wrangler でも読み出せない）
# - 結果には Worker の URL が出る。Issue などの公開の場所に貼らない
set -uo pipefail

URL="${1:-}"
[ -n "$URL" ] || { echo "使い方: bash $0 <WorkerのURL>" >&2; exit 2; }
cd "$(dirname "$0")/../worker" || exit 1
[ -x node_modules/.bin/wrangler ] || { echo "Wrangler がありません。worker/ で npm install を実行してください" >&2; exit 1; }
URL="${URL%/}"
NG=0
# 端末に出すときだけ色を付ける（NO_COLOR を設定すると色なし）
if [ -t 1 ] && [ -z "${NO_COLOR:-}" ]; then G=$'\e[32m' R=$'\e[1;31m' Y=$'\e[33m' B=$'\e[1m' X=$'\e[0m'; else G= R= Y= B= X=; fi
ok()   { echo "  ${G}✓${X} $*"; }
ng()   { echo "  ${R}✗ $*${X}"; NG=$((NG+1)); }
skip() { echo "  ${Y}? $*${X}"; }

echo "${B}== 1. Cloudflare へのログイン${X}"
if npx wrangler whoami >/dev/null 2>&1; then ok "ログインしている"; else ng "ログインしていない（npx wrangler login）"; exit 1; fi

echo "${B}== 2. シークレット（名前だけ）${X}"
names=$(npx wrangler secret list 2>/dev/null)
for s in FIREBASE_PROJECT_ID GCP_SERVICE_ACCOUNT_JSON ALLOWED_EMAILS; do
  echo "$names" | grep -qw "$s" && ok "$s がある" || ng "$s がない（npx wrangler secret put $s）"
done

echo "${B}== 3. 公開した Worker${X}"
body=$(curl -sS -m 15 -w '\n%{http_code}' "$URL/" 2>/dev/null)
code=$(echo "$body" | tail -1)
if [ "$code" = 404 ] && echo "$body" | grep -q '"error":"not_found"'; then
  ok "$URL が {\"error\":\"not_found\"} を返した"
else
  ng "$URL の応答が想定と違う（HTTP $code）。npm run deploy を確かめる"
fi

echo "${B}== 4. 定期実行（毎日 日本時間3時）${X}"
dep=$(npx wrangler deployments list 2>/dev/null | head -40)
if [ -n "$dep" ]; then
  echo "$dep" | grep -m1 -E 'Created|Author|Version' >/dev/null && ok "公開の履歴がある" || skip "公開の履歴を読めなかった"
else
  skip "公開の履歴を読めなかった"
fi
grep -q '"0 18 \* \* \*"' wrangler.jsonc && ok "wrangler.jsonc の定期実行は 0 18 * * *（公開すると登録される）" || ng "wrangler.jsonc に 0 18 * * * がない"
echo "    管理画面の Worker の「Settings → Triggers → Cron Triggers」に 0 18 * * * が出ているかは、目で見る"

echo
[ "$NG" -eq 0 ] && echo "${G}${B}合計: ✗ 0 件${X}" || echo "${R}合計: ✗ $NG 件${X}"
echo "終わったら worker/ で npx wrangler logout を実行する"
[ "$NG" -eq 0 ]

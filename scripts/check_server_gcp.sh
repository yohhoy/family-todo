#!/usr/bin/env bash
# 家族TODOアプリ: 本番の Firebase / Google Cloud の設定を確かめる（読み取りだけ）
#
# 使い方（Google Cloud Shell で、Firebase の管理者アカウントのまま）:
#   git clone https://github.com/yohhoy/family-todo     # 2回目からは、このフォルダで git pull
#   bash family-todo/scripts/check_server_gcp.sh <プロジェクトID>
#
# - 何も作らず、変えず、有効にもしない。gcloud の「API を有効にしますか」には自動で No と答える
# - ルールは、このリポジトリの firebase/firestore.rules と比べる
# - APIキーの文字列、鍵の中身、トークンは表示せず、ファイルにも残さない
# - 結果にはプロジェクト ID と、オーナーと編集者のメールアドレスが出る。Issue などの公開の場所に貼らない
set -uo pipefail

P="${1:-}"
[ -n "$P" ] || { echo "使い方: bash $0 <プロジェクトID>" >&2; exit 2; }
export CLOUDSDK_CORE_DISABLE_PROMPTS=1
RULES="$(cd "$(dirname "$0")/.." && pwd)/firebase/firestore.rules"
[ -f "$RULES" ] || { echo "firebase/firestore.rules がありません。リポジトリごと取ってきて実行してください" >&2; exit 1; }
SA="family-todo-workers@${P}.iam.gserviceaccount.com"
NG=0
# 端末に出すときだけ色を付ける（NO_COLOR を設定すると色なし）
if [ -t 1 ] && [ -z "${NO_COLOR:-}" ]; then G=$'\e[32m' R=$'\e[1;31m' Y=$'\e[33m' B=$'\e[1m' X=$'\e[0m'; else G= R= Y= B= X=; fi
ok()   { echo "  ${G}✓${X} $*"; }
ng()   { echo "  ${R}✗ $*${X}"; NG=$((NG+1)); }
skip() { echo "  ${Y}? $*${X}"; }

command -v gcloud >/dev/null || { echo "gcloud がありません。Google Cloud Shell で実行してください" >&2; exit 1; }
command -v jq >/dev/null || { echo "jq がありません" >&2; exit 1; }
if ! TOKEN=$(gcloud auth print-access-token); then
  echo "gcloud のアクセストークンを取れませんでした（理由は上の gcloud の表示）" >&2
  echo "Cloud Shell なら、gcloud auth list でアカウントを確かめ、承認の画面が出たら「承認」を押してからやり直してください" >&2
  exit 1
fi
# トークンは、ほかのプロセスから見えるコマンドの引数に載せず、ファイルの形で curl に渡す（printf はシェルの組み込み）
api() { curl -sS -H @<(printf 'Authorization: Bearer %s\n' "$TOKEN") -H "x-goog-user-project: $P" "$@"; }

echo "${B}== 対象プロジェクト: $P${X}"

echo "${B}== 1. Authentication（Google だけ有効）${X}"
cfg=$(api "https://identitytoolkit.googleapis.com/admin/v2/projects/$P/config")
if echo "$cfg" | jq -e '.signIn' >/dev/null 2>&1; then
  for k in email phoneNumber anonymous; do
    if [ "$(echo "$cfg" | jq -r ".signIn.$k.enabled // false")" = true ]; then ng "$k が有効になっている"; else ok "$k は無効"; fi
  done
else
  skip "設定を読めなかった: $(echo "$cfg" | jq -r '.error.message // "応答なし"' 2>/dev/null | head -1)"
fi
idp=$(api "https://identitytoolkit.googleapis.com/admin/v2/projects/$P/defaultSupportedIdpConfigs")
if echo "$idp" | jq -e 'has("error") | not' >/dev/null 2>&1; then
  on=$(echo "$idp" | jq -r '[.defaultSupportedIdpConfigs[]? | select(.enabled) | .name | split("/") | last] | join(",")')
  if [ "$on" = "google.com" ]; then ok "有効なプロバイダは google.com だけ"; else ng "有効なプロバイダ: ${on:-なし}（google.com だけのはず）"; fi
else
  skip "プロバイダの一覧を読めなかった"
fi

echo "${B}== 2. Firestore（場所とルール）${X}"
db=$(gcloud firestore databases describe --database='(default)' --project "$P" --format=json 2>/dev/null)
if [ -n "$db" ]; then
  loc=$(echo "$db" | jq -r '.locationId'); typ=$(echo "$db" | jq -r '.type')
  [ "$loc" = "asia-northeast1" ] && ok "場所は asia-northeast1" || ng "場所が $loc"
  [ "$typ" = "FIRESTORE_NATIVE" ] && ok "ネイティブモード" || ng "種類が $typ"
else
  skip "データベースを読めなかった"
fi
rs=$(api "https://firebaserules.googleapis.com/v1/projects/$P/releases/cloud.firestore" | jq -r '.rulesetName // empty' 2>/dev/null)
if [ -n "$rs" ]; then
  deployed=$(api "https://firebaserules.googleapis.com/v1/$rs" | jq -r '.source.files[0].content // empty' 2>/dev/null)
  if [ -z "$deployed" ]; then
    skip "反映済みのルールを読めなかった"
  elif diff -q <(sed -e 's/[[:space:]]*$//' <<<"$deployed") <(sed -e 's/[[:space:]]*$//' "$RULES") >/dev/null; then
    ok "反映済みのルールが firebase/firestore.rules と同じ"
  else
    ng "反映済みのルールが firebase/firestore.rules と違う（リポジトリが最新かを確かめ、firebase/ で npm run deploy をやり直す）"
  fi
else
  ng "ルールを読めないか、反映されていない（firebase/ で npm run deploy）"
fi
code=$(curl -s -o /dev/null -w '%{http_code}' "https://firestore.googleapis.com/v1/projects/$P/databases/(default)/documents/families/test")
[ "$code" = 403 ] && ok "サインインなしの families/test の読み取りは拒否（403）" || ng "サインインなしの読み取りが $code を返した（403 のはず）"

echo "${B}== 3. インデックス（todos の done 昇順, doneAt 降順）${X}"
idx=$(gcloud firestore indexes composite list --project "$P" --format=json 2>/dev/null)
if [ -n "$idx" ]; then
  st=$(echo "$idx" | jq -r '[.[] | select((.name|contains("/collectionGroups/todos/")) and .queryScope=="COLLECTION"
        and ([.fields[] | select(.fieldPath!="__name__") | "\(.fieldPath):\(.order)"] == ["done:ASCENDING","doneAt:DESCENDING"])) | .state] | first // "なし"')
  case "$st" in READY) ok "有効（READY）";; CREATING) skip "作成中。数分おいてもう一度";; *) ng "見つからない（状態: $st）";; esac
else
  skip "インデックスを読めなかった"
fi

echo "${B}== 4. サービスアカウント family-todo-workers${X}"
pol=$(gcloud projects get-iam-policy "$P" --format=json 2>/dev/null)
if [ -n "$pol" ]; then
  roles=$(echo "$pol" | jq -r --arg m "serviceAccount:$SA" '[.bindings[] | select(.members | index($m)) | .role] | sort | join(",")')
  if [ "$roles" = "roles/datastore.user,roles/firebasecloudmessaging.admin" ]; then
    ok "ロールは datastore.user と firebasecloudmessaging.admin の2つだけ"
  else
    ng "ロール: ${roles:-なし}（roles/datastore.user と roles/firebasecloudmessaging.admin の2つのはず）"
    echo "$roles" | grep -q firebasenotifications && echo "      ※ firebasenotifications.* は非推奨の別ロール。外して firebasecloudmessaging.admin を付ける"
  fi
  echo "  - オーナーと編集者（知らないアカウントがないか目で見る）:"
  echo "$pol" | jq -r '.bindings[] | select(.role=="roles/owner" or .role=="roles/editor") | .role as $r | .members[] | "      \($r)  \(.)"'
else
  skip "IAM を読めなかった"
fi
keys=$(gcloud iam service-accounts keys list --iam-account "$SA" --managed-by=user --project "$P" --format='value(name)' 2>/dev/null | wc -l | tr -d ' ')
case "$keys" in
  1) ok "利用者が作った鍵は1つ（Worker に登録したもの）";;
  0) ng "鍵がない（Worker の GCP_SERVICE_ACCOUNT_JSON に登録した鍵が消えている）";;
  *) skip "鍵が $keys 個ある。手元での試し用の鍵が残っていれば、使い終わったら消す";;
esac

echo "${B}== 5. FCM API${X}"
if gcloud services list --enabled --project "$P" --format='value(config.name)' 2>/dev/null | grep -qx fcm.googleapis.com; then
  ok "Firebase Cloud Messaging API（V1）が有効"
else
  ng "fcm.googleapis.com が有効になっていない"
fi

echo "${B}== 6. APIキーの制限${X}"
ak=$(gcloud services api-keys list --project "$P" --format=json 2>/dev/null)
if [ -n "$ak" ] && [ "$ak" != "[]" ]; then
  want="fcmregistrations.googleapis.com,firebaseinstallations.googleapis.com,firestore.googleapis.com,identitytoolkit.googleapis.com,securetoken.googleapis.com"
  while read -r k; do
    n=$(echo "$k" | jq -r '.displayName')
    apis=$(echo "$k" | jq -r '[.restrictions.apiTargets[]?.service] | sort | join(",")')
    case "$n" in
      "Android key"*)
        pk=$(echo "$k" | jq -r '[.restrictions.androidKeyRestrictions.allowedApplications[]? | select(.packageName=="jp.yoh.android.familytodo")] | length')
        [ "$pk" -ge 1 ] && ok "Android key: パッケージ名と SHA-1 の登録 $pk 件（リリース後はデバッグ用を外して1件に）" || ng "Android key: アプリの制限がない"
        [ "$apis" = "$want" ] && ok "Android key: API は5つだけ" || ng "Android key: API が ${apis:-制限なし}" ;;
      "Browser key"*)
        ref=$(echo "$k" | jq -r '[.restrictions.browserKeyRestrictions.allowedReferrers[]?] | join(",")')
        [ "$ref" = "https://${P}.firebaseapp.com/*" ] && ok "Browser key: ウェブサイトの制限あり" || ng "Browser key: ウェブサイトの制限が ${ref:-なし}"
        [ "$apis" = "identitytoolkit.googleapis.com,securetoken.googleapis.com" ] && ok "Browser key: API は2つだけ" || ng "Browser key: API が ${apis:-制限なし}" ;;
      *) skip "ほかのキー「$n」がある。心当たりがなければ確かめる" ;;
    esac
  done < <(echo "$ak" | jq -c '.[]')
else
  skip "APIキーを読めなかった（API Keys API が無効なら、コンソールの「認証情報」で目で見る）"
fi

echo "${B}== 7. 料金${X}"
be=$(gcloud billing projects describe "$P" --format='value(billingEnabled)' 2>/dev/null)
case "$be" in
  False|false) ok "課金アカウントはつながっていない（Spark プラン）";;
  True|true) ng "課金アカウントがつながっている";;
  *) skip "読めなかった。Firebase コンソール左下が Spark か目で見る";;
esac

echo
echo "（✗ の数は下の「合計」に出る。✗ と ? だけ見ればよい）"
[ "$NG" -eq 0 ] && echo "${G}${B}合計: ✗ 0 件${X}" || echo "${R}合計: ✗ $NG 件${X}"
[ "$NG" -eq 0 ]

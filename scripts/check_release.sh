#!/usr/bin/env bash
# リリース版の APK をビルドし、名前で探しているものが、縮小と難読化で消えていないかを確かめる。
#   - リソース削減（isShrinkResources）: サインインや Firebase に使う文字列
#   - R8（isMinifyEnabled）: ウィジェットのボタンの処理（ActionCallback）のコンストラクタ。消えると、押しても何も起きない
# E2E はデバッグ版を使い、Google の画面も通らないので、消えていても気づけない。
#
#   scripts/check_release.sh    # 配布する APK を作るとき。android/app/google-services.json が要る
set -euo pipefail
source "$(dirname "$0")/lib.sh"

# google-services.json から作られ、アプリか Firebase が名前で探す文字列
NAMES="default_web_client_id google_app_id google_api_key gcm_defaultSenderId project_id"

[ -f "$ROOT/android/app/google-services.json" ] || { echo "Error: android/app/google-services.json がありません（docs/server-setup.md）" >&2; exit 1; }
AAPT2=$(ls "$ANDROID_HOME"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -1)
[ -n "$AAPT2" ] || { echo "Error: aapt2 がありません（Android SDK の Build-Tools）" >&2; exit 1; }
DEXDUMP=$(ls "$ANDROID_HOME"/build-tools/*/dexdump 2>/dev/null | sort -V | tail -1)
[ -n "$DEXDUMP" ] || { echo "Error: dexdump がありません（Android SDK の Build-Tools）" >&2; exit 1; }

# Glance がクラス名から作る処理。ソースから拾うので、足したときもここは直さなくてよい
ACTIONS=$(grep -rhoE 'class +[A-Za-z0-9_]+ *: *ActionCallback' "$ROOT/android/app/src/main/java" | awk '{ sub(/:.*/, "", $2); print $2 }' || true)
[ -n "$ACTIONS" ] || { echo "Error: ActionCallback のクラスがソースに見つかりません（書き方が変わったら、このスクリプトの探し方を直す）" >&2; exit 1; }

# 前に作った APK を調べてしまわないよう、消してから作る
OUT="$ROOT/android/app/build/outputs/apk/release"
rm -f "$OUT"/*.apk
(cd "$ROOT/android" && ./gradlew -q assembleRelease)
APK=$(ls "$OUT"/*.apk)

RESOURCES=$("$AAPT2" dump resources "$APK")
missing=""
for name in $NAMES; do
  grep -qE " string/$name\$" <<<"$RESOURCES" || missing="$missing $name"
done
if [ -n "$missing" ]; then
  echo "Error: リリース版から消えている値:$missing" >&2
  echo "  android/app/src/main/res/raw/keep.xml に足す。google-services.json に無い値なら、ダウンロードし直す" >&2
  exit 1
fi

# 引数なしのコンストラクタが残っているクラス（Lパッケージ/名前; の形）
CONSTRUCTIBLE=$("$DEXDUMP" "$APK" | awk -F"'" '
  /Class descriptor/ { class = $2 }
  /^ +name +:/ { name = $2 }
  /^ +type +:/ { if (name == "<init>" && $2 == "()V") print class; name = "" }')
missing=""
for name in $ACTIONS; do
  grep -qE "/$name;\$" <<<"$CONSTRUCTIBLE" || missing="$missing $name"
done
if [ -n "$missing" ]; then
  echo "Error: リリース版で作れない、ウィジェットのボタンの処理:$missing" >&2
  echo "  android/app/proguard-rules.pro の ActionCallback のルールを確かめる" >&2
  exit 1
fi
echo "リリース版に必要な値と、ウィジェットのボタンの処理があります: $APK"

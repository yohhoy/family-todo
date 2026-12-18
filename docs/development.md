# 開発の手順

手元での開発、動作確認、テストの手順をまとめる。ビルドとデプロイのコマンドは README、要件とテストの対応表は `docs/test-plan.md` を見る。

## 必要な環境

| 必要なもの | 使う場面 | 設定 |
|---|---|---|
| JDK | Gradle、Firebase エミュレータ | Android Studio 同梱の JDK を使う。`export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"` と `export PATH="$JAVA_HOME/bin:$PATH"` |
| Android SDK | Gradle | `android/local.properties` に `sdk.dir` が無ければ `export ANDROID_HOME="$HOME/Library/Android/sdk"` |
| Node.js | `worker/`、`firebase/` | それぞれのフォルダで `npm install` |
| API 37 の Android エミュレータ | E2E、動作確認 | AVD 名は `familytodo_api37` |

うまく動かないとき、よくある原因は次の2つ。
- Firebase エミュレータが `java -version` で失敗する: Java が `PATH` に無い
- Gradle が「SDK location not found」で止まる: `ANDROID_HOME` も `local.properties` も無い

## テストの実行

ふだんは `scripts/check.sh` でまとめて流す。結果はスイートごとの件数と失敗の中身だけを出し、詳しいログは `$TMPDIR/family-todo-check/` に残す。JDK と Android SDK の場所は、指定が無ければ既定値を使う。

| 段階 | 中身 | 時間の目安 |
|---|---|---|
| `scripts/check.sh`（quick） | Android の単体テストと lint、Worker の型検査と単体テスト | 約10秒（ビルド済みのとき） |
| `scripts/check.sh full` | quick に加えて、Worker の結合テストと Firestore ルールのテスト | 約1分 |
| `scripts/check.sh e2e` | E2E | 約2分（エミュレータの起動を含む） |
| `scripts/check.sh all` | full と e2e | 約2〜3分 |

個別に動かすときのコマンドは次のとおり。

| テスト | 実行 |
|---|---|
| Android 単体 | `cd android && ./gradlew testDebugUnitTest lintDebug` |
| Worker 単体 | `cd worker && npm run typecheck && npm test` |
| Worker 結合（Firestore エミュレータ） | `cd worker && npm run test:emulator` |
| Firestore ルール | `cd firebase && npm test` |
| E2E | 下の「E2E テスト」 |

`worker/` の `npm test` は、エミュレータが無いと結合テストを飛ばす（skipped と表示され、失敗にはならない）。結合テストは `npm run test:emulator` で必ず動かす。

## E2E テスト

`scripts/e2e.sh`（または `scripts/check.sh e2e`）を実行する。次の順に進める。
1. Android 端末がつながっていなければ、エミュレータ `familytodo_api37` を画面なしで起動する（別の AVD は `FAMILY_TODO_AVD` で指定）
2. Firebase エミュレータ（Firestore、Auth）と Worker（`npm run dev:emulator`）が動いていなければ起動する
3. `adb reverse` をする
4. `connectedDebugAndroidTest` をエミュレータ向けの設定で実行する
5. 自分で起動したもの（エミュレータ、Worker、Firebase エミュレータ）を止める。もとから動いていたものは残す

テストのたびに、アプリのデータとエミュレータの中身を消す。

1件だけ動かすときは、引数でクラスとテストの名前を渡す（`--tests` は使えない）:

```
scripts/e2e.sh -Pandroid.testInstrumentationRunnerArguments.class=jp.yoh.android.familytodo.e2e.FamilyTodoE2ETest#todoLifecycle
```

結果は `android/app/build/outputs/androidTest-results/connected/debug/` に出る。

## ローカルでの動作確認（本番の Firebase を使わない）

1. `cd firebase && npm run emulators`。Firestore は 8080、Auth は 9099、プロジェクトは `demo-family-todo`
2. `cd worker && npm run dev:emulator`
   - 127.0.0.1:8787 で動く
   - エミュレータ用のトークンは、`demo-` で始まるプロジェクトでだけ受け付ける
3. Android エミュレータで、次の3つのポートを `adb reverse` する:
   - `adb reverse tcp:8080 tcp:8080`
   - `adb reverse tcp:9099 tcp:9099`
   - `adb reverse tcp:8787 tcp:8787`
4. `cd android && ./gradlew installDebug -Pfamilytodo.useFirebaseEmulators=true -Pfamilytodo.workerBaseUrl=http://127.0.0.1:8787`
5. ログイン画面のエミュレータ用の欄に `parent@example.com` を入れる。このアカウントは家族を作れる

エミュレータの中身は次で消せる。
- Firestore: `curl -X DELETE "http://127.0.0.1:8080/emulator/v1/projects/demo-family-todo/databases/(default)/documents"`
- Auth: `curl -X DELETE "http://127.0.0.1:9099/emulator/v1/projects/demo-family-todo/accounts"`

## 設計書と手順書の写しを更新する

原本は Claude Docs にあり、`docs/design.md` と `docs/server-setup.md` はその写し。原本を直したら、次の手順で写しも合わせる。

1. 原本のタブを Markdown で書き出す（Doc の Export、または Claude に依頼する）
2. 写しのファイルを置き換える
3. `git diff` で、直した箇所だけが変わったことを確かめる

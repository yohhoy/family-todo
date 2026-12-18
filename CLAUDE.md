# CLAUDE.md

家族共有TODOアプリ。返答・コメント・コミットメッセージは日本語で書く。

## 正とする資料

- 仕様は `docs/design.md`（設計書）、サーバー側の手順は `docs/server-setup.md`。どちらも Claude Doc の写しで、元の Doc を直したら書き出し直す
- 設計書と違う実装にするときは、先に設計書側の変更をユーザーに相談する。コード中のコメントは「設計書N章」の形で根拠を示している

## 守ること

- `google-services.json`、署名鍵、サービスアカウントの JSON、`.dev.vars` はコミットしない（`.gitignore` 済み。新しい種類の秘密情報を足すときは `.gitignore` も足す）
- パッケージ名は `jp.yoh.android.familytodo`。対応は Android 17（API 37）以降のみ
- コミットはユーザーに頼まれたときか、承認された作業の区切りで行う。push はしない（リモート未設定）

## フォルダとコマンド

| フォルダ | 内容 | 主なコマンド |
|---|---|---|
| `android/` | アプリとウィジェット（Compose、Glance） | `./gradlew testDebugUnitTest lintDebug assembleDebug` |
| `worker/` | Cloudflare Worker `family-todo-workers` | `npm run typecheck`、`npm test`、`npm run test:emulator` |
| `firebase/` | Firestore のルールとインデックス | `npm test`（ルールのテスト） |

Gradle には JDK が必要。`export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"`。

## テスト

- 要件とテストの対応表、手動チェックリストは `docs/test-plan.md`。要件やテストを変えたら表も直す
- 不具合を直したら回帰テストを足す（自動化できなければ手動チェックリストへ）
- E2E は `scripts/e2e.sh`（Android エミュレータを起動しておく）。1件だけなら
  `-Pandroid.testInstrumentationRunnerArguments.class=jp.yoh.android.familytodo.e2e.FamilyTodoE2ETest#<名前>`

## ローカルでの動作確認（本番の Firebase を使わない）

1. `cd firebase && npm run emulators`（Firestore 8080、Auth 9099、プロジェクト `demo-family-todo`）
2. `cd worker && npm run dev:emulator`（127.0.0.1:8787。`demo-` で始まるプロジェクトでだけエミュレータ用トークンを受け付ける）
3. Android エミュレータで `adb reverse tcp:8080 tcp:8080`、`tcp:9099`、`tcp:8787`
4. `./gradlew installDebug -Pfamilytodo.useFirebaseEmulators=true -Pfamilytodo.workerBaseUrl=http://127.0.0.1:8787`
5. ログイン画面のエミュレータ用欄に `parent@example.com`（家族を作れるアカウント）を入れる

## 落とし穴

- Firestore エミュレータは、トランザクション付きの GET（`?transaction=`）で応答が返らない。Worker のトランザクション内の読み取りは `:batchGet` を使う
- Glance の `ActionCallback` はブロードキャストの受信中に動くので、長い処理（サーバーからの取得など）を待つと ANR でアプリが終了させられる。長い処理は WorkManager に渡す
- Google Play 開発者サービスが応答しない環境（エミュレータの一部など）では FCM のトピック登録が完了しない。取得処理をそこで止めないよう、時間で打ち切っている
- 端末内データ（`LocalState`）の項目を変えるときは、古い保存ファイルを読めること（既定値を持たせる）を保つ。`LocalStoreTest` で確かめる

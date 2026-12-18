# 家族共有TODOアプリ

家族専用の共有TODOアプリ（Android専用、ホーム画面ウィジェットが主役）。サーバー側は Firebase（Spark）と Cloudflare Workers（無料）だけで動かす。

| フォルダ | 中身 |
| --- | --- |
| `android/` | Android アプリ本体とウィジェット。Android Studio ではこのフォルダを開く |
| `worker/` | Cloudflare Worker `family-todo-workers`（`package.json` と `wrangler.jsonc`） |
| `firebase/` | Firestore のセキュリティルールとインデックス（Firebase CLI で反映） |
| `docs/` | 設計書と手順書の写し |

設計と手順の原本は Claude Docs にあり、`docs/` はその写し（どちらも 2026-12-18 時点）。

- [設計書](https://claude.ai/artifact/Qa5NZxnHKa7D56dkojwyG7) → `docs/design.md`
- [サーバー側セットアップ手順書](https://claude.ai/artifact/XLoNME4hM9t3gmEaCfefhQ) → `docs/server-setup.md`

## コミットしないもの

`.gitignore` 済み。どれもリポジトリの外（パスワードマネージャーなど）で管理する。

- `android/app/google-services.json`
- 署名鍵（`*.jks`）と `android/keystore.properties`
- サービスアカウントの鍵 JSON（Workers のシークレットに登録したら PC から消す）
- `worker/.dev.vars`

## android/

```
cd android
./gradlew :app:assembleDebug        # デバッグ版の APK
./gradlew :app:testDebugUnitTest    # 単体テスト（並び順のルールなど）
```

- `app/google-services.json` を置くと Google Services プラグインが有効になる。無くてもビルドは通るが Firebase は動かない
- `local.properties` に Workers の URL を書く: `familytodo.workerBaseUrl=https://family-todo-workers.<サブドメイン>.workers.dev`
- リリース署名は `keystore.properties`（`android/` 直下）に書く:

  ```
  storeFile=../path/to/family-todo-release.jks
  storePassword=...
  keyAlias=release
  keyPassword=...
  ```

  `storeFile` は `android/` からの相対パス。

## worker/

```
cd worker
npm install
npm run typecheck
npm test                 # 単体テスト（IDトークンの検証など）
npm run test:emulator    # Firestore エミュレータ上で各エンドポイントを動かす（先に firebase/ で npm install）
npx wrangler login
npm run deploy
```

`wrangler.jsonc` の `FIREBASE_PROJECT_ID` を実際のプロジェクト ID に置き換える。シークレットは `npx wrangler secret put GCP_SERVICE_ACCOUNT_JSON` と `ALLOWED_EMAILS`（手順書6章）。手元で動かすときは `.dev.vars.example` を `.dev.vars` にコピーする。

## firebase/

```
cd firebase
npm install             # Firebase CLI とテスト用のパッケージ（このフォルダに入る）
npm test                # エミュレータでセキュリティルールを確かめる
npx firebase use --add  # プロジェクトを選び、別名は default
npm run deploy          # ルールとインデックスを反映
```

エミュレータには Java が要る。Android Studio 同梱の JDK を使う場合は
`export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"` と `PATH="$JAVA_HOME/bin:$PATH"` を先に設定する。

`firestore.rules` は設計書14章のコードそのまま。設計書を変えたらこちらも合わせる。

## E2E テスト（手元のエミュレータだけで動かす）

```
# Android Studio の Device Manager などで API 37 のエミュレータを起動しておく
scripts/e2e.sh
```

Firebase エミュレータ（Firestore、Auth）と Worker（`npm run dev:emulator`）が動いていなければ起動し、
`adb reverse` をしてから `connectedDebugAndroidTest` をエミュレータ向けの設定で実行する。テストのたびにエミュレータの中身を消す。
どの要件をどのテストで確かめているかと、リリース前の手動チェックリストは `docs/test-plan.md`。

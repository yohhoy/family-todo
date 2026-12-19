# 家族共有TODOアプリ

家族専用の共有TODOアプリ（Android専用、ホーム画面ウィジェットが主役）。サーバー側は Firebase（Spark）と Cloudflare Workers（無料）だけで動かす。

![左は TODO の一覧を表示したウィジェット、右は TODO の編集シート](docs/images/screenshots.png)

| フォルダ | 中身 |
| --- | --- |
| `android/` | Android アプリ本体とウィジェット。Android Studio ではこのフォルダを開く |
| `worker/` | Cloudflare Worker `family-todo-workers`（`package.json` と `wrangler.jsonc`） |
| `firebase/` | Firestore のセキュリティルールとインデックス（Firebase CLI で反映） |
| `docs/` | 下の資料 |

- [設計書](docs/design.md): 仕様と内部設計
- [サーバー側セットアップ手順書](docs/server-setup.md): Firebase と Cloudflare Workers の用意、運用
- [開発の手順](docs/development.md): 必要な環境、テストの実行、E2E、ローカルでの動作確認
- [テスト計画](docs/test-plan.md): 要件とテストの対応表、リリース前の手動チェックリスト

## コミットしないもの

`.gitignore` 済み。どれもリポジトリの外（パスワードマネージャーなど）で管理する。

- `android/app/google-services.json`
- 署名鍵（`*.jks`）と `android/keystore.properties`
- サービスアカウントの鍵 JSON（Workers のシークレットに登録したら PC から消す）
- `worker/.dev.vars`
- `firebase/.firebaserc`（Firebase のプロジェクト ID が入る。`wrangler.jsonc` などコミットするファイルにも、ID を書かない）

## android/

```
cd android
./gradlew :app:assembleDebug        # デバッグ版の APK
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

## worker/ と firebase/ の反映

初回の準備（ログイン、プロジェクト ID、シークレット）は手順書4章と6章。

```
(cd worker && npm run deploy)      # Worker を公開
(cd firebase && npm run deploy)    # ルールとインデックスを反映
```

## ライセンス

[MIT License](LICENSE)。ただし、次のものは Apache License 2.0 に従う。

- `android/app/src/main/res/drawable/` のアイコンのうち、Google の Material Icons によるもの（`ic_launcher_foreground.xml` 以外）
- Gradle Wrapper（`android/gradlew`、`android/gradlew.bat`、`android/gradle/wrapper/gradle-wrapper.jar`）

# CLAUDE.md

家族共有TODOアプリ。返答・コメント・コミットメッセージは日本語で書く。

## 正とする資料

- 仕様は `docs/design.md`（設計書）、サーバー側の手順は `docs/server-setup.md`。どちらも Claude Doc の写し。原本を直したら写しも更新する（手順は `docs/development.md`）
- 設計書と違う実装にするときは、先に設計書の変更をユーザーに相談する。コード中のコメントは「設計書N章」の形で根拠を示している

## 守ること

- `google-services.json`、署名鍵、サービスアカウントの JSON、`.dev.vars` はコミットしない（`.gitignore` 済み）。新しい種類の秘密情報を足すときは、`.gitignore` も足す
- パッケージ名は `jp.yoh.android.familytodo`。対応は Android 17（API 37）以降のみ
- 作業の区切りごとに、テストが通った状態でコミットする。push はしない（リモート未設定）
- 不具合を直したら、回帰テストを足す。自動化できなければ、`docs/test-plan.md` の手動チェックリストに足す
- 要件やテストを変えたら、`docs/test-plan.md` の対応表も直す

## どこに何があるか

| 場所 | 中身 |
|---|---|
| `android/` | アプリとウィジェット。作業するときは `android/CLAUDE.md` も読む |
| `worker/` | Cloudflare Worker。作業するときは `worker/CLAUDE.md` も読む |
| `firebase/` | Firestore のルールとインデックス。`npm test` でルールのテスト（Java が要る）。`firestore.rules` は設計書14章に合わせる |
| `docs/development.md` | 必要な環境、テストの実行、E2E、ローカルでの動作確認 |
| `docs/test-plan.md` | 要件とテストの対応表、リリース前の手動チェックリスト |

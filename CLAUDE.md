# CLAUDE.md

家族共有TODOアプリ。返答・コメント・コミットメッセージは日本語で書く。

## 正とする資料

- 仕様は `docs/design.md`（設計書）、サーバー側の手順は `docs/server-setup.md`。どちらもこのリポジトリの Markdown が原本で、直接直す（以前の原本だった Claude Doc は参照しない）
- 設計書と違う実装にするときは、先に設計書の変更をユーザーに相談する。コード中のコメントは「設計書N章」の形で根拠を示している

## 守ること

- `google-services.json`、署名鍵、サービスアカウントの JSON、`.dev.vars` はコミットしない（`.gitignore` 済み）。新しい種類の秘密情報を足すときは、`.gitignore` も足す
- パッケージ名は `jp.yoh.android.familytodo`。対応は Android 17（API 37）以降のみ
- 作業の区切りごとに、テストが通った状態でコミットする。push はユーザーに頼まれたときに、頼まれたブランチだけを行う（GitHub で公開しているので、`--all` や `--mirror` は使わない）
- 不具合を直したら、回帰テストを足す。自動化できなければ、`docs/test-plan.md` の手動チェックリストに足す
- 要件やテストを変えたら、`docs/test-plan.md` の対応表も直す

## 確かめ方

`scripts/check.sh` で流し、要約だけを見る（XML やログを直接読むのは失敗したときだけ）。変えたものに応じて段階を選ぶ。

| 変えたもの | 段階 |
|---|---|
| Android のロジック、Worker の入力チェックなど | `scripts/check.sh`（quick） |
| 同期、Firestore への書き込みの形、ルール、Worker のエンドポイント | `scripts/check.sh full` |
| 画面、ウィジェット、E2E が通る操作の流れ | `scripts/check.sh e2e` も |
| コミットの前の大きな変更（リファクタなど） | `scripts/check.sh all` |

`full`、`e2e`、`all` は、この PC で同時に1つしか動かない。使用中なら 75 で終わるので、`--wait` を付けて順番を待つ（自分で見張りを書かない）。

## 複数のセッションで並行して作業するとき

- ファイルを変える前に `git status` を見る。自分のものでない未コミットの変更があれば、触らず、コミットにも含めず、別の worktree とブランチで作業する
- コミットは `git add` でファイルを指定し、自分の変更だけを入れる
- `main` への統合は1セッションずつ行う。統合した状態で、変更に応じた段階のテストを通してからコミットする
- 作業を終えるか中断するときは、未コミットの変更、残りの作業、ブランチ名を報告に書く
- 統合が済み、未保存のものがない worktree とブランチは消す
- テストが見込みの2倍かかったら、待ち続けずに、ログ、端末、Mac のスリープを調べる（時間の目安は `docs/development.md`）

## どこに何があるか

| 場所 | 中身 |
|---|---|
| `android/` | アプリとウィジェット。作業するときは `android/CLAUDE.md` も読む |
| `worker/` | Cloudflare Worker。作業するときは `worker/CLAUDE.md` も読む |
| `firebase/` | Firestore のルールとインデックス。`npm test` でルールのテスト（Java が要る）。`firestore.rules` は設計書14章に合わせる |
| `docs/development.md` | フォルダ構成、必要な環境、ビルドと反映、テストの実行、E2E、ローカルでの動作確認 |
| `docs/test-plan.md` | 要件とテストの対応表、リリース前の手動チェックリスト |

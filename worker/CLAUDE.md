# worker/ で作業するとき

Cloudflare Worker `family-todo-workers`（設計書12章）。

- TypeScript は、typescript-eslint が 7 に対応するまで 6.0 に留める
- `npm test` だけでは結合テストが飛ばされ、それでも成功と表示される。エンドポイントを変えたら `scripts/check.sh full` で結合テストも流す

## 作り方

- エンドポイントの処理は `src/app.ts` に置く。外部とのやり取り（Firestore、IDトークンの検証、FCM、時刻）は `Deps` で受け取り、テストで差し替える
- 入力チェックは `src/http.ts` に置く。エラーは `HttpError` で、決まった短いコードだけを返す
- ログに出すのは、エラーの種類と、決まった文面の理由だけ。IDトークン、招待コード、TODO やカテゴリの中身、鍵、アクセストークンは出さない
  - 例外は `describeForLog`（`src/errors.ts`）を通して記録する。`e.message` を直接出さない
  - 理由も出したいエラーは `ReasonError` で投げる。文面は固定にし、入れてよい値は HTTP のステータスだけ（発行元のエラーコードは、決めた一覧にあるものだけ）

## エミュレータ用の切り替え

- `FIRESTORE_EMULATOR_HOST` を設定したときだけ、署名のないエミュレータ用トークンを受け付け、FCM には送らずログに出すだけにする
- 切り替えが動くのは、プロジェクト ID が `demo-` で始まるときだけ（`src/index.ts`）。本番で認証を素通りさせないよう、この条件を緩めない

## 落とし穴

- Firestore エミュレータは、トランザクション付きの GET（`?transaction=`）に応答しない。トランザクション内の読み取りは `:batchGet` で行う（`Firestore.get` がそうしている）

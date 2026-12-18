# worker/ で作業するとき

Cloudflare Worker `family-todo-workers`（設計書12章）。テストの動かし方は `docs/development.md`。

- 確かめるときは `scripts/check.sh`（ルートの CLAUDE.md の「確かめ方」）。ESLint（`npm run lint`）も quick に入っている
- TypeScript は 6.0 に留めている。typescript-eslint が 7 に対応していないため。対応したら上げてよい
- `npm test` だけでは結合テストが飛ばされ、それでも成功と表示される。エンドポイントを変えたら `scripts/check.sh full` で結合テストも流す

## 作り方

- エンドポイントの処理は `src/app.ts` に置く。外部とのやり取り（Firestore、IDトークンの検証、FCM、時刻）は `Deps` で受け取る。テストでは、これらをエミュレータや偽物に差し替える
- 入力チェックは `src/http.ts` に置く。エラーは `HttpError` で、決まった短いコードだけを返す
- ログには、IDトークン、招待コード、TODO やカテゴリの中身を出さない。出すのはエラーの種類だけにする

## エミュレータ用の切り替え

- `FIRESTORE_EMULATOR_HOST` を設定したときだけ、署名のないエミュレータ用トークンを受け付ける。FCM には送らず、ログに出すだけにする
- この切り替えは、プロジェクト ID が `demo-` で始まるときにしか動かない（`src/index.ts`）。本番で認証を素通りさせないため。この条件を緩めない

## 落とし穴

- Firestore エミュレータは、トランザクション付きの GET（`?transaction=`）に応答しない。トランザクション内の読み取りは `:batchGet` で行う（`Firestore.get` がそうしている）

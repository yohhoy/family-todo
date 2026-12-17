/**
 * family-todo-workers
 *
 * 家族共有TODOアプリのサーバー側処理（設計書12章）。
 * 各エンドポイントの中身はこれから実装する。いまは入口と型だけを用意している。
 *
 * ログには IDトークン、招待コード、TODO やカテゴリの中身を出さないこと（設計書12章）。
 */

export interface Env {
  /** Firebase のプロジェクト ID（wrangler.jsonc の vars） */
  FIREBASE_PROJECT_ID: string;
  /** サービスアカウント family-todo-workers の鍵 JSON（シークレット） */
  GCP_SERVICE_ACCOUNT_JSON: string;
  /** 家族を作成できる Google アカウントのメールアドレス。小文字・カンマ区切り（シークレット） */
  ALLOWED_EMAILS: string;
}

type Handler = (request: Request, env: Env, ctx: ExecutionContext) => Promise<Response>;

const notImplemented: Handler = async () => json({ error: "not_implemented" }, 501);

/** POST のみを受け付けるエンドポイント */
const routes: Record<string, Handler> = {
  // 家族の端末へ「更新あり」を FCM トピック family_{familyId} に高優先度で送る
  "/notify": notImplemented,
  // 許可リストの人だけが家族を作る。families・「未分類」カテゴリ・users を1トランザクションで書く
  "/families/create": notImplemented,
  // 招待コードで家族に加わる（コード確認・使用済み記録・メンバー追加を1トランザクションで）
  "/join": notImplemented,
  // 招待コード（英数字10桁、24時間、1回限り）を発行する
  "/invite": notImplemented,
  // 移動先を指定してカテゴリを削除する（deleting → TODO移動 → 削除 → changedAt → 通知）
  "/categories/delete": notImplemented,
};

export default {
  async fetch(request, env, ctx): Promise<Response> {
    const { pathname } = new URL(request.url);
    const handler = routes[pathname];
    if (!handler) return json({ error: "not_found" }, 404);
    if (request.method !== "POST") return json({ error: "method_not_allowed" }, 405);
    try {
      return await handler(request, env, ctx);
    } catch (e) {
      // 中身を出さないよう、エラーの種類だけを記録する
      console.error(`unhandled error at ${pathname}: ${e instanceof Error ? e.name : typeof e}`);
      return json({ error: "internal" }, 500);
    }
  },

  // 毎日 UTC 18:00（日本時間 3:00）。deleted == true かつ deletedAt から30日を過ぎた TODO を物理削除する
  async scheduled(_controller, _env, _ctx): Promise<void> {
    // TODO: families を順に読み、各家族の todos を「deletedAt が30日より前」で絞り、
    //       削除直前に deleted == true を確かめてから削除する
  },
} satisfies ExportedHandler<Env>;

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8" },
  });
}

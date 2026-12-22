/**
 * family-todo-workers の入口。環境変数とシークレットから Deps を組み立て、app.ts に渡す。
 */
import { type Deps, handleRequest, parseAllowedEmails, purgeOldTodos } from "./app";
import { describeForLog } from "./errors";
import { sendFamilyUpdate } from "./fcm";
import { Firestore } from "./firestore";
import { getAccessToken, verifyEmulatorIdToken, verifyIdToken } from "./jwt";

export interface Env {
  /** Firebase のプロジェクト ID（シークレット。公開リポジトリに載せないため） */
  FIREBASE_PROJECT_ID: string;
  /** サービスアカウント family-todo-workers の鍵 JSON（シークレット） */
  GCP_SERVICE_ACCOUNT_JSON: string;
  /** 家族の作成と招待コードの発行ができる Google アカウントのメールアドレス。カンマ区切り（シークレット） */
  ALLOWED_EMAILS: string;
  /**
   * 手元の Firebase エミュレータにつなぐときだけ設定する（npm run dev:emulator）。
   * 例: "127.0.0.1:8080"。本番の設定には書かない。
   */
  FIRESTORE_EMULATOR_HOST?: string;
}

/** 本番とエミュレータで同じ部分 */
function commonDeps(env: Env): Pick<Deps, "allowedEmails" | "now"> {
  return { allowedEmails: parseAllowedEmails(env.ALLOWED_EMAILS), now: () => new Date() };
}

/**
 * Firebase エミュレータ用の Deps。署名のない IDトークンを受け入れ、FCM は送らずにログへ出す。
 * 誤って本番で有効になって認証を素通りしないよう、プロジェクト ID が demo- で始まるとき
 * （Firebase がローカル専用と見なすプロジェクト）にしか使わない。
 */
function makeEmulatorDeps(env: Env, host: string): Deps {
  if (!env.FIREBASE_PROJECT_ID.startsWith("demo-")) {
    throw new Error("FIRESTORE_EMULATOR_HOST requires a demo- project id");
  }
  return {
    ...commonDeps(env),
    fs: new Firestore(env.FIREBASE_PROJECT_ID, async () => "owner", `http://${host}/v1`),
    verifyIdToken: async (t) => verifyEmulatorIdToken(t, env.FIREBASE_PROJECT_ID),
    sendFamilyUpdate: async (familyId, sender) => {
      console.log(`[emulator] would notify family_${familyId} (sender: ${sender ?? "none"})`);
    },
  };
}

function makeDeps(env: Env): Deps {
  if (env.FIRESTORE_EMULATOR_HOST) return makeEmulatorDeps(env, env.FIRESTORE_EMULATOR_HOST);
  const token = () => getAccessToken(env.GCP_SERVICE_ACCOUNT_JSON);
  return {
    ...commonDeps(env),
    fs: new Firestore(env.FIREBASE_PROJECT_ID, token),
    verifyIdToken: (t) => verifyIdToken(t, env.FIREBASE_PROJECT_ID),
    sendFamilyUpdate: async (familyId, sender) => {
      try {
        await sendFamilyUpdate(env.FIREBASE_PROJECT_ID, await token(), familyId, sender);
      } catch (e) {
        // 通知が届かなくても1時間おきの定期更新で反映されるので、呼び出し自体は成功にする
        console.error(`notify failed: ${describeForLog(e)}`);
      }
    },
  };
}

export default {
  async fetch(request, env): Promise<Response> {
    return handleRequest(request, makeDeps(env));
  },

  // 毎日 UTC 18:00（日本時間 3:00）。削除から30日、完了から90日を過ぎた TODO を物理削除する（設計書12章）
  async scheduled(_controller, env): Promise<void> {
    const purged = await purgeOldTodos(makeDeps(env));
    console.log(`purged ${purged} todos`);
  },
} satisfies ExportedHandler<Env>;

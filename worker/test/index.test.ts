import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import worker, { type Env } from "../src/index";
import { SECURETOKEN_JWKS_URL, base64UrlEncode, resetKeyCache } from "../src/jwt";
import { RS256, makeKey, makeServiceAccount } from "./service-account";

const encode = (v: object) => base64UrlEncode(JSON.stringify(v));

function claims(project: string) {
  const sec = Math.floor(Date.now() / 1000);
  return {
    iss: `https://securetoken.google.com/${project}`,
    aud: project,
    sub: "alice",
    iat: sec - 10,
    auth_time: sec - 10,
    exp: sec + 3600,
  };
}

/** エミュレータが出すのと同じ、署名のないトークン */
const unsignedToken = (project: string) => `${encode({ alg: "none" })}.${encode(claims(project))}.`;

const notify = (token: string, env: Env) =>
  worker.fetch(
    new Request("https://worker.test/notify", { method: "POST", headers: { authorization: `Bearer ${token}` } }),
    env,
  );

/** 入口の組み立て: 本番とエミュレータの切り替え（worker/CLAUDE.md「エミュレータ用の切り替え」）と、本番の部品のつなぎ方 */
describe("worker entry", () => {
  let requests: { url: string; authorization: string | null }[];
  /** 外への通信はすべてここで受ける。想定しない宛先なら失敗させる */
  let reply: (url: string) => Response;

  beforeEach(() => {
    resetKeyCache();
    requests = [];
    reply = (url) => {
      throw new Error(`unexpected request: ${url}`);
    };
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      requests.push({ url, authorization: new Headers(init?.headers).get("authorization") });
      return reply(url);
    });
  });
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  const familyDocs = (url: string): Response | null => {
    const name = url.slice(url.indexOf("projects/"));
    if (url.endsWith("/users/alice")) return Response.json({ name, fields: { familyId: { stringValue: "fam1" } } });
    if (url.endsWith("/families/fam1")) {
      return Response.json({ name, fields: { memberUids: { arrayValue: { values: [{ stringValue: "alice" }] } } } });
    }
    return null;
  };

  it("refuses the emulator switch outside demo- projects, before any request", async () => {
    const env: Env = {
      FIREBASE_PROJECT_ID: "family-todo",
      GCP_SERVICE_ACCOUNT_JSON: "",
      ALLOWED_EMAILS: "",
      FIRESTORE_EMULATOR_HOST: "127.0.0.1:8080",
    };
    await expect(notify(unsignedToken("family-todo"), env)).rejects.toThrow("requires a demo- project id");
    await expect(worker.scheduled({} as ScheduledController, env)).rejects.toThrow("requires a demo- project id");
    expect(requests).toEqual([]);
  });

  it("never accepts unsigned tokens without the emulator switch, even for a demo- project", async () => {
    for (const project of ["family-todo", "demo-family-todo"]) {
      const env: Env = { FIREBASE_PROJECT_ID: project, GCP_SERVICE_ACCOUNT_JSON: "", ALLOWED_EMAILS: "" };
      expect((await notify(unsignedToken(project), env)).status).toBe(401);
    }
    expect(requests).toEqual([]);
  });

  it("talks only to the emulator in emulator mode, and does not send FCM", async () => {
    vi.spyOn(console, "log").mockImplementation(() => undefined);
    reply = (url) => familyDocs(url) ?? new Response("{}", { status: 500 });
    const env: Env = {
      FIREBASE_PROJECT_ID: "demo-family-todo",
      GCP_SERVICE_ACCOUNT_JSON: "",
      ALLOWED_EMAILS: "",
      FIRESTORE_EMULATOR_HOST: "127.0.0.1:8080",
    };
    expect((await notify(unsignedToken("demo-family-todo"), env)).status).toBe(200);
    expect(requests.length).toBeGreaterThan(0);
    expect(requests.every((r) => r.url.startsWith("http://127.0.0.1:8080/"))).toBe(true);
  });

  it("uses the service account token in production, and succeeds even if FCM fails", async () => {
    // 通知が届かなくても定期更新で反映されるので、/notify は成功にする
    const logged = vi.spyOn(console, "error").mockImplementation(() => undefined);
    const pair = await makeKey();
    const jwk = await crypto.subtle.exportKey("jwk", pair.publicKey);
    const body = `${encode({ alg: "RS256", kid: "k1" })}.${encode(claims("family-todo"))}`;
    const sig = new Uint8Array(await crypto.subtle.sign(RS256, pair.privateKey, new TextEncoder().encode(body)));
    const idToken = `${body}.${base64UrlEncode(sig)}`;
    reply = (url) => {
      if (url === SECURETOKEN_JWKS_URL) return Response.json({ keys: [{ ...jwk, kid: "k1" }] });
      if (url === "https://oauth2.googleapis.com/token") return Response.json({ access_token: "access", expires_in: 3600 });
      return familyDocs(url) ?? new Response("{}", { status: 500 });
    };
    const env: Env = {
      FIREBASE_PROJECT_ID: "family-todo",
      GCP_SERVICE_ACCOUNT_JSON: (await makeServiceAccount()).json,
      ALLOWED_EMAILS: "",
    };
    expect((await notify(idToken, env)).status).toBe(200);
    const google = requests.filter((r) => /\/\/(firestore|fcm)\./.test(r.url));
    expect(google.at(-1)!.url).toBe("https://fcm.googleapis.com/v1/projects/family-todo/messages:send");
    expect(google.every((r) => r.authorization === "Bearer access")).toBe(true);
    expect(logged).toHaveBeenCalledWith("notify failed: fcm send failed: 500");
  });
});

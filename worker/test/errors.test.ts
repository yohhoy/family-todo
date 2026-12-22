import { afterEach, describe, expect, it, vi } from "vitest";
import { type Deps, handleRequest } from "../src/app";
import { ReasonError, describeForLog } from "../src/errors";
import { Firestore, FirestoreError } from "../src/firestore";
import { getAccessToken } from "../src/jwt";
import { makeServiceAccount } from "./service-account";

describe("describeForLog", () => {
  it("shows the reason only for errors whose message is ours", () => {
    expect(describeForLog(new ReasonError("fcm send failed: 500"))).toBe("fcm send failed: 500");
    expect(describeForLog(new FirestoreError(403, "PERMISSION_DENIED"))).toBe("firestore 403 PERMISSION_DENIED");
    expect(describeForLog(new Error("SECRET"))).toBe("Error");
    expect(describeForLog(new SyntaxError("Unexpected token 'S', \"SECRET\" is not valid JSON"))).toBe("SyntaxError");
    expect(describeForLog("SECRET")).toBe("string");
  });
});

/** 2026-12-21 に、登録した鍵の不備で家族を作れず、ログに「Error」としか出なかった */
describe("the log when a family cannot be created", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  async function logOf(secret: string, tokenReply: () => Response): Promise<string> {
    const logged = vi.spyOn(console, "error").mockImplementation(() => undefined);
    const fetcher = (async () => tokenReply()) as unknown as typeof fetch;
    const deps: Deps = {
      fs: new Firestore("family-todo", () => getAccessToken(secret, fetcher)),
      verifyIdToken: async () => ({
        uid: "alice",
        email: "alice@example.com",
        emailVerified: true,
        signInProvider: "google.com",
      }),
      sendFamilyUpdate: async () => undefined,
      allowedEmails: new Set(["alice@example.com"]),
      now: () => new Date(),
    };
    const res = await handleRequest(
      new Request("https://worker.test/families/create", {
        method: "POST",
        headers: { authorization: "Bearer ID-TOKEN" },
        body: JSON.stringify({ nickname: "ママ" }),
      }),
      deps,
    );
    // 理由はログにだけ出し、アプリには返さない
    expect(res.status).toBe(500);
    expect(await res.json()).toEqual({ error: "internal" });
    expect(logged).toHaveBeenCalledTimes(1);
    return logged.mock.calls[0]!.join(" ");
  }

  const unused = () => {
    throw new Error("unexpected request");
  };
  const prefix = "unhandled error at /families/create: ";

  it("names what is wrong with the registered key, without its content", async () => {
    const { json } = await makeServiceAccount();
    const sa = JSON.parse(json) as Record<string, string>;
    // 途中で切れた JSON、項目の不足、JSON だが中身が違う、鍵の途中が欠けたもの、鍵に使えない文字
    expect(await logOf(json.slice(0, 200), unused)).toBe(`${prefix}GCP_SERVICE_ACCOUNT_JSON is not valid JSON`);
    vi.restoreAllMocks();
    for (const secret of [JSON.stringify({ client_email: "SECRET" }), "null"]) {
      expect(await logOf(secret, unused)).toBe(`${prefix}GCP_SERVICE_ACCOUNT_JSON lacks client_email/private_key`);
      vi.restoreAllMocks();
    }
    for (const private_key of [sa.private_key!.slice(0, 200), "SECRET!"]) {
      expect(await logOf(JSON.stringify({ ...sa, private_key }), unused)).toBe(
        `${prefix}GCP_SERVICE_ACCOUNT_JSON has a broken private_key`,
      );
      vi.restoreAllMocks();
    }
  });

  it("shows only known error codes from the token endpoint", async () => {
    const { json } = await makeServiceAccount();
    const cases: [Response, string][] = [
      [Response.json({ error: "invalid_grant", error_description: "SECRET" }, { status: 400 }), "token endpoint returned 400 invalid_grant"],
      [Response.json({ error: "SECRET" }, { status: 400 }), "token endpoint returned 400"],
      [new Response("SECRET", { status: 503 }), "token endpoint returned 503"],
      [new Response("SECRET"), "token endpoint returned no access_token"],
    ];
    for (const [reply, reason] of cases) {
      expect(await logOf(json, () => reply)).toBe(prefix + reason);
      vi.restoreAllMocks();
    }
  });
});

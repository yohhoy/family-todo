import { describe, expect, it } from "vitest";
import { ACCESS_TOKEN_SCOPES, base64UrlDecode, getAccessToken } from "../src/jwt";
import { makeServiceAccount } from "./service-account";

const now = 1_800_000_000_000;
const sec = now / 1000;

/** トークンの発行元の代わり。呼ばれるたびに違うトークンを返し、届いた本文を記録する */
function tokenEndpoint(reply: (n: number) => Response = (n) => Response.json({ access_token: `token-${n}`, expires_in: 3600 })) {
  const calls: { url: string; body: URLSearchParams }[] = [];
  const fetcher = (async (url: string, init: RequestInit) => {
    calls.push({ url, body: init.body as URLSearchParams });
    return reply(calls.length);
  }) as unknown as typeof fetch;
  return { calls, fetcher };
}

const decode = (part: string) => JSON.parse(new TextDecoder().decode(base64UrlDecode(part))) as Record<string, unknown>;

/**
 * Firestore と FCM に使うアクセストークン（設計書12章）。ここが壊れると本番の全エンドポイントが動かない。
 * キャッシュは鍵の JSON ごとなので、テストごとに新しい鍵を作れば互いに影響しない
 */
describe("getAccessToken", () => {
  it("exchanges a JWT signed with the service account key", async () => {
    const { json, publicKey } = await makeServiceAccount();
    const { calls, fetcher } = tokenEndpoint();
    expect(await getAccessToken(json, fetcher, now)).toBe("token-1");

    expect(calls[0]!.url).toBe("https://oauth2.googleapis.com/token");
    expect(calls[0]!.body.get("grant_type")).toBe("urn:ietf:params:oauth:grant-type:jwt-bearer");
    const [h, p, s] = calls[0]!.body.get("assertion")!.split(".") as [string, string, string];
    expect(decode(h)).toEqual({ alg: "RS256", typ: "JWT" });
    expect(decode(p)).toEqual({
      iss: "worker@example.iam.gserviceaccount.com",
      scope: ACCESS_TOKEN_SCOPES.join(" "),
      aud: "https://oauth2.googleapis.com/token",
      iat: sec,
      exp: sec + 3600,
    });
    const signed = new TextEncoder().encode(`${h}.${p}`);
    expect(await crypto.subtle.verify("RSASSA-PKCS1-v1_5", publicKey, base64UrlDecode(s), signed)).toBe(true);
  });

  it("reuses the token until one minute before it expires", async () => {
    const { json } = await makeServiceAccount();
    const { calls, fetcher } = tokenEndpoint();
    await getAccessToken(json, fetcher, now);
    expect(await getAccessToken(json, fetcher, now + 3_539_000)).toBe("token-1");
    expect(calls).toHaveLength(1);
    expect(await getAccessToken(json, fetcher, now + 3_540_000)).toBe("token-2");
  });

  it("does not reuse a token issued for another key", async () => {
    const { fetcher } = tokenEndpoint();
    expect(await getAccessToken((await makeServiceAccount()).json, fetcher, now)).toBe("token-1");
    expect(await getAccessToken((await makeServiceAccount()).json, fetcher, now)).toBe("token-2");
  });

  it("fails without leaking the key when the secret or the reply is broken", async () => {
    const { fetcher } = tokenEndpoint();
    await expect(getAccessToken("{secret", fetcher, now)).rejects.toThrow("GCP_SERVICE_ACCOUNT_JSON is not valid JSON");
    await expect(getAccessToken("{}", fetcher, now)).rejects.toThrow("lacks client_email/private_key");
    const { json } = await makeServiceAccount();
    const refused = tokenEndpoint(() => new Response("{}", { status: 401 }));
    await expect(getAccessToken(json, refused.fetcher, now)).rejects.toThrow("token endpoint returned 401");
    const empty = tokenEndpoint(() => Response.json({}));
    await expect(getAccessToken(json, empty.fetcher, now)).rejects.toThrow("no access_token");
  });
});

import { beforeEach, describe, expect, it } from "vitest";
import { base64UrlEncode, resetKeyCache, verifyEmulatorIdToken, verifyIdToken } from "../src/jwt";

const PROJECT = "demo-family-todo";
const RS256 = { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" } as const;

async function makeKey() {
  return crypto.subtle.generateKey(
    { ...RS256, modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]) },
    true,
    ["sign", "verify"],
  );
}

async function sign(key: CryptoKey, header: object, payload: object): Promise<string> {
  const h = base64UrlEncode(JSON.stringify(header));
  const p = base64UrlEncode(JSON.stringify(payload));
  const sig = new Uint8Array(await crypto.subtle.sign(RS256, key, new TextEncoder().encode(`${h}.${p}`)));
  return `${h}.${p}.${base64UrlEncode(sig)}`;
}

describe("verifyIdToken", () => {
  let pair: CryptoKeyPair;
  let fetcher: typeof fetch;
  const now = 1_800_000_000_000;
  const sec = now / 1000;
  const claims = {
    iss: `https://securetoken.google.com/${PROJECT}`,
    aud: PROJECT,
    sub: "alice",
    iat: sec - 10,
    auth_time: sec - 10,
    exp: sec + 3600,
    email: "Alice@Example.com",
    email_verified: true,
    firebase: { sign_in_provider: "google.com" },
  };

  beforeEach(async () => {
    resetKeyCache();
    pair = await makeKey();
    const jwk = await crypto.subtle.exportKey("jwk", pair.publicKey);
    fetcher = (async () =>
      new Response(JSON.stringify({ keys: [{ ...jwk, kid: "k1", alg: "RS256" }] }), {
        headers: { "cache-control": "public, max-age=3600" },
      })) as typeof fetch;
  });

  it("accepts a valid token", async () => {
    const t = await sign(pair.privateKey, { alg: "RS256", kid: "k1" }, claims);
    expect(await verifyIdToken(t, PROJECT, fetcher, now)).toEqual({
      uid: "alice",
      email: "Alice@Example.com",
      emailVerified: true,
      signInProvider: "google.com",
    });
  });

  it.each([
    ["expired", { exp: sec - 1 }],
    ["wrong audience", { aud: "other" }],
    ["wrong issuer", { iss: "https://securetoken.google.com/other" }],
    ["issued in the future", { iat: sec + 3600 }],
    ["empty subject", { sub: "" }],
  ])("rejects a token: %s", async (_, override) => {
    const t = await sign(pair.privateKey, { alg: "RS256", kid: "k1" }, { ...claims, ...override });
    expect(await verifyIdToken(t, PROJECT, fetcher, now)).toBeNull();
  });

  it("rejects a token signed by another key", async () => {
    const other = await makeKey();
    const t = await sign(other.privateKey, { alg: "RS256", kid: "k1" }, claims);
    expect(await verifyIdToken(t, PROJECT, fetcher, now)).toBeNull();
  });

  it("rejects an unknown kid and alg none", async () => {
    expect(await verifyIdToken(await sign(pair.privateKey, { alg: "RS256", kid: "zz" }, claims), PROJECT, fetcher, now)).toBeNull();
    expect(await verifyIdToken(await sign(pair.privateKey, { alg: "none", kid: "k1" }, claims), PROJECT, fetcher, now)).toBeNull();
    expect(await verifyIdToken("garbage", PROJECT, fetcher, now)).toBeNull();
  });
});

describe("verifyEmulatorIdToken", () => {
  const now = 1_800_000_000_000;
  const sec = now / 1000;
  const claims = {
    iss: `https://securetoken.google.com/${PROJECT}`,
    aud: PROJECT,
    sub: "u1",
    iat: sec,
    auth_time: sec,
    exp: sec + 3600,
    email: "a@example.com",
    email_verified: true,
    firebase: { sign_in_provider: "google.com" },
  };
  const unsigned = (header: object, payload: object) =>
    `${base64UrlEncode(JSON.stringify(header))}.${base64UrlEncode(JSON.stringify(payload))}.`;

  it("reads an unsigned emulator token", () => {
    expect(verifyEmulatorIdToken(unsigned({ alg: "none" }, claims), PROJECT, now)?.uid).toBe("u1");
  });

  it("still checks the claims and refuses signed-looking tokens", () => {
    expect(verifyEmulatorIdToken(unsigned({ alg: "none" }, { ...claims, aud: "x" }), PROJECT, now)).toBeNull();
    expect(verifyEmulatorIdToken(unsigned({ alg: "RS256" }, claims), PROJECT, now)).toBeNull();
  });
});

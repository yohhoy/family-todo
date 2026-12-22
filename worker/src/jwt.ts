/**
 * JWT まわり: Firebase の IDトークンの検証と、サービスアカウントのアクセストークン用 JWT の署名。
 * 無料プランは CPU 時間が短いため、公開鍵とアクセストークンは有効期限まで使い回す（手順書6章）。
 */
import { ReasonError } from "./errors";

const encoder = new TextEncoder();
const decoder = new TextDecoder();

export function base64UrlEncode(data: Uint8Array | string): string {
  const bytes = typeof data === "string" ? encoder.encode(data) : data;
  let bin = "";
  for (const b of bytes) bin += String.fromCharCode(b);
  return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export function base64UrlDecode(s: string): Uint8Array<ArrayBuffer> {
  if (!/^[A-Za-z0-9_-]*$/.test(s)) throw new Error("bad base64url");
  const b64 = s.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((s.length + 3) % 4);
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

const RS256 = { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" } as const;

// ---------------------------------------------------------------------------
// Firebase IDトークンの検証
// ---------------------------------------------------------------------------

/** 検証済みの IDトークンから取り出した値 */
export interface VerifiedUser {
  uid: string;
  email: string | null;
  emailVerified: boolean;
  signInProvider: string | null;
}

/** securetoken の公開鍵（JWK 形式）。x509 版と同じ鍵を JWK で配っている */
export const SECURETOKEN_JWKS_URL =
  "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";

interface KeyCache {
  keys: Map<string, CryptoKey>;
  expiresAt: number;
}
let keyCache: KeyCache | null = null;

/** テスト用: 公開鍵のキャッシュを捨てる */
export function resetKeyCache(): void {
  keyCache = null;
}

async function getPublicKey(kid: string, fetcher: typeof fetch, now: number): Promise<CryptoKey | null> {
  if (keyCache && keyCache.expiresAt > now) {
    const k = keyCache.keys.get(kid);
    // 鍵の入れ替え直後に未知の kid が来たら、取り直す
    if (k) return k;
  }
  const res = await fetcher(SECURETOKEN_JWKS_URL);
  if (!res.ok) throw new ReasonError(`jwks fetch failed: ${res.status}`);
  const body = await res.json<{ keys?: JsonWebKey[] }>();
  const keys = new Map<string, CryptoKey>();
  for (const jwk of body.keys ?? []) {
    const id = (jwk as { kid?: string }).kid;
    if (!id || jwk.kty !== "RSA") continue;
    keys.set(id, await crypto.subtle.importKey("jwk", { kty: "RSA", n: jwk.n, e: jwk.e }, RS256, false, ["verify"]));
  }
  const maxAge = /max-age=(\d+)/.exec(res.headers.get("cache-control") ?? "")?.[1];
  keyCache = { keys, expiresAt: now + (maxAge ? Number(maxAge) * 1000 : 3600_000) };
  return keys.get(kid) ?? null;
}

const CLOCK_SKEW_SEC = 300;

/**
 * IDトークンの署名、発行元、対象のプロジェクト、有効期限をすべて検証する（設計書12章）。
 * 不正なら null を返す。理由はログに出さない（トークンの中身を出さないため）。
 */
export async function verifyIdToken(
  token: string,
  projectId: string,
  fetcher: typeof fetch = fetch,
  nowMs: number = Date.now(),
): Promise<VerifiedUser | null> {
  const parts = token.split(".");
  if (parts.length !== 3) return null;
  const [h, p, s] = parts as [string, string, string];
  let header: { alg?: string; kid?: string };
  let payload: Record<string, unknown>;
  let signature: Uint8Array<ArrayBuffer>;
  try {
    header = JSON.parse(decoder.decode(base64UrlDecode(h))) as typeof header;
    payload = JSON.parse(decoder.decode(base64UrlDecode(p))) as typeof payload;
    signature = base64UrlDecode(s);
  } catch {
    return null;
  }
  if (header.alg !== "RS256" || typeof header.kid !== "string") return null;

  const key = await getPublicKey(header.kid, fetcher, nowMs);
  if (!key) return null;
  const ok = await crypto.subtle.verify(RS256, key, signature, encoder.encode(`${h}.${p}`));
  if (!ok) return null;

  return checkClaims(payload, projectId, nowMs);
}

/**
 * Firebase Auth エミュレータが発行した IDトークン（署名なし、alg "none"）を読む。
 * エミュレータ用の切り替え（index.ts）からだけ使う。本番では使わない。
 */
export function verifyEmulatorIdToken(token: string, projectId: string, nowMs: number = Date.now()): VerifiedUser | null {
  const parts = token.split(".");
  if (parts.length < 2) return null;
  try {
    const header = JSON.parse(decoder.decode(base64UrlDecode(parts[0]!))) as { alg?: string };
    if (header.alg !== "none") return null;
    const payload = JSON.parse(decoder.decode(base64UrlDecode(parts[1]!))) as Record<string, unknown>;
    return checkClaims(payload, projectId, nowMs);
  } catch {
    return null;
  }
}

function checkClaims(payload: Record<string, unknown>, projectId: string, nowMs: number): VerifiedUser | null {
  const now = Math.floor(nowMs / 1000);
  const exp = payload.exp;
  const iat = payload.iat;
  const authTime = payload.auth_time;
  const sub = payload.sub;
  if (payload.iss !== `https://securetoken.google.com/${projectId}`) return null;
  if (payload.aud !== projectId) return null;
  if (typeof exp !== "number" || exp <= now) return null;
  if (typeof iat !== "number" || iat > now + CLOCK_SKEW_SEC) return null;
  if (typeof authTime !== "number" || authTime > now + CLOCK_SKEW_SEC) return null;
  if (typeof sub !== "string" || sub.length === 0 || sub.length > 128) return null;

  const firebase = (payload.firebase ?? {}) as { sign_in_provider?: unknown };
  return {
    uid: sub,
    email: typeof payload.email === "string" ? payload.email : null,
    emailVerified: payload.email_verified === true,
    signInProvider: typeof firebase.sign_in_provider === "string" ? firebase.sign_in_provider : null,
  };
}

// ---------------------------------------------------------------------------
// サービスアカウントのアクセストークン
// ---------------------------------------------------------------------------

interface ServiceAccount {
  client_email: string;
  private_key: string;
  token_uri?: string;
}

export const ACCESS_TOKEN_SCOPES = [
  "https://www.googleapis.com/auth/datastore",
  "https://www.googleapis.com/auth/firebase.messaging",
];

/** 発行元が返すエラーの種類（RFC 6749 の 5.2）。応答をそのままログに出さないよう、この中にあるものだけを理由に使う */
const OAUTH_ERRORS: ReadonlySet<string> = new Set([
  "invalid_request",
  "invalid_client",
  "invalid_grant",
  "unauthorized_client",
  "unsupported_grant_type",
  "invalid_scope",
]);

let tokenCache: { token: string; expiresAt: number; source: string } | null = null;

function pemToDer(pem: string): Uint8Array<ArrayBuffer> {
  const b64 = pem.replace(/-----(BEGIN|END) PRIVATE KEY-----/g, "").replace(/\s+/g, "");
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

/** サービスアカウントの鍵 JSON から、Firestore と FCM 用のアクセストークンを得る */
export async function getAccessToken(
  serviceAccountJson: string,
  fetcher: typeof fetch = fetch,
  nowMs: number = Date.now(),
): Promise<string> {
  if (tokenCache && tokenCache.source === serviceAccountJson && tokenCache.expiresAt > nowMs + 60_000) {
    return tokenCache.token;
  }
  let sa: ServiceAccount | null;
  try {
    sa = JSON.parse(serviceAccountJson) as ServiceAccount | null;
  } catch {
    throw new ReasonError("GCP_SERVICE_ACCOUNT_JSON is not valid JSON");
  }
  if (!sa?.client_email || !sa.private_key) throw new ReasonError("GCP_SERVICE_ACCOUNT_JSON lacks client_email/private_key");
  const tokenUri = sa.token_uri ?? "https://oauth2.googleapis.com/token";
  const iat = Math.floor(nowMs / 1000);
  const header = base64UrlEncode(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claims = base64UrlEncode(
    JSON.stringify({ iss: sa.client_email, scope: ACCESS_TOKEN_SCOPES.join(" "), aud: tokenUri, iat, exp: iat + 3600 }),
  );
  let key: CryptoKey;
  try {
    key = await crypto.subtle.importKey("pkcs8", pemToDer(sa.private_key), RS256, false, ["sign"]);
  } catch {
    throw new ReasonError("GCP_SERVICE_ACCOUNT_JSON has a broken private_key");
  }
  const sig = new Uint8Array(await crypto.subtle.sign(RS256, key, encoder.encode(`${header}.${claims}`)));
  const assertion = `${header}.${claims}.${base64UrlEncode(sig)}`;

  const res = await fetcher(tokenUri, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion }),
  });
  // 読めない応答は null にする。JSON.parse の例外には応答の断片（トークンなど）が入ることがある
  const body = await res.json<{ access_token?: string; expires_in?: number; error?: unknown } | null>().catch(() => null);
  if (!res.ok) {
    const code = typeof body?.error === "string" && OAUTH_ERRORS.has(body.error) ? ` ${body.error}` : "";
    throw new ReasonError(`token endpoint returned ${res.status}${code}`);
  }
  if (!body?.access_token) throw new ReasonError("token endpoint returned no access_token");
  tokenCache = {
    token: body.access_token,
    expiresAt: nowMs + (body.expires_in ?? 3600) * 1000,
    source: serviceAccountJson,
  };
  return body.access_token;
}

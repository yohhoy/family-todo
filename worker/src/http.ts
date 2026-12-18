/** エンドポイントが返すエラー。message は固定の短い識別子だけにし、利用者の入力やトークンは含めない */
export class HttpError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
  ) {
    super(code);
    this.name = "HttpError";
  }
}

export function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8" },
  });
}

/** リクエスト本文を JSON オブジェクトとして読む。空の本文は {} とみなす */
export async function readJsonObject(request: Request): Promise<Record<string, unknown>> {
  const text = await request.text();
  if (text.length > 16 * 1024) throw new HttpError(413, "body_too_large");
  if (text.trim() === "") return {};
  let value: unknown;
  try {
    value = JSON.parse(text);
  } catch {
    throw new HttpError(400, "invalid_json");
  }
  if (typeof value !== "object" || value === null || Array.isArray(value)) {
    throw new HttpError(400, "invalid_json");
  }
  return value as Record<string, unknown>;
}

/** 文字数（Unicode のコードポイント数）。設計書の「特別な数え方をせず、そのまま数える」に合わせる */
export function charCount(s: string): number {
  return [...s].length;
}

export const NICKNAME_MAX = 20;

/** ニックネーム: 前後の空白を除いて1〜20文字（設計書13章） */
export function parseNickname(value: unknown): string {
  if (typeof value !== "string") throw new HttpError(400, "invalid_nickname");
  const name = value.trim();
  const n = charCount(name);
  if (n < 1 || n > NICKNAME_MAX) throw new HttpError(400, "invalid_nickname");
  return name;
}

/** Firestore のドキュメント ID として受け付ける文字列（英数字・_・-、1〜128文字） */
export function parseDocId(value: unknown, code: string): string {
  if (typeof value !== "string" || !/^[A-Za-z0-9_-]{1,128}$/.test(value)) {
    throw new HttpError(400, code);
  }
  return value;
}

/** 送信元端末の Firebase インストール ID（任意）。自分が送った通知を見分けるのに使う（設計書12章） */
export function parseInstallationId(value: unknown): string | null {
  if (value === undefined || value === null) return null;
  if (typeof value !== "string" || !/^[A-Za-z0-9_-]{1,200}$/.test(value)) {
    throw new HttpError(400, "invalid_installation_id");
  }
  return value;
}

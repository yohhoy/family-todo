/**
 * Cloud Firestore の REST API（v1）を使う最小限のクライアント。
 * ドキュメントのパスは "families/abc/todos/xyz" のように、documents/ より後ろを渡す。
 */

export type FsValue =
  | { nullValue: null }
  | { booleanValue: boolean }
  | { integerValue: string }
  | { doubleValue: number }
  | { timestampValue: string }
  | { stringValue: string }
  | { arrayValue: { values?: FsValue[] } }
  | { mapValue: { fields?: Record<string, FsValue> } };

export type Fields = Record<string, FsValue>;

/** サーバー時刻を書き込む印（setToServerValue: REQUEST_TIME に変換する） */
export const SERVER_TIME: unique symbol = Symbol("serverTime");
/** 配列に、まだ入っていない値だけを足す印 */
export class ArrayUnion {
  constructor(readonly values: unknown[]) {}
}

export function encodeValue(v: unknown): FsValue {
  if (v === null || v === undefined) return { nullValue: null };
  if (typeof v === "boolean") return { booleanValue: v };
  if (typeof v === "number") {
    return Number.isInteger(v) ? { integerValue: String(v) } : { doubleValue: v };
  }
  if (typeof v === "string") return { stringValue: v };
  if (v instanceof Date) return { timestampValue: v.toISOString() };
  if (Array.isArray(v)) return { arrayValue: { values: v.map(encodeValue) } };
  if (typeof v === "object") {
    return { mapValue: { fields: encodeFields(v as Record<string, unknown>) } };
  }
  throw new Error(`cannot encode ${typeof v}`);
}

export function encodeFields(obj: Record<string, unknown>): Fields {
  const out: Fields = {};
  for (const [k, v] of Object.entries(obj)) out[k] = encodeValue(v);
  return out;
}

export function decodeValue(v: FsValue): unknown {
  if ("nullValue" in v) return null;
  if ("booleanValue" in v) return v.booleanValue;
  if ("integerValue" in v) return Number(v.integerValue);
  if ("doubleValue" in v) return v.doubleValue;
  if ("timestampValue" in v) return new Date(v.timestampValue);
  if ("stringValue" in v) return v.stringValue;
  if ("arrayValue" in v) return (v.arrayValue.values ?? []).map(decodeValue);
  if ("mapValue" in v) return decodeFields(v.mapValue.fields ?? {});
  return undefined; // referenceValue などは使わない
}

export function decodeFields(fields: Fields): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(fields)) out[k] = decodeValue(v);
  return out;
}

/** フィールドパスの1区切り。英数字以外を含む（uid が数字で始まるなど）ときはバッククォートで囲む */
export function quoteSegment(segment: string): string {
  if (/^[A-Za-z_][A-Za-z0-9_]*$/.test(segment)) return segment;
  return "`" + segment.replace(/\\/g, "\\\\").replace(/`/g, "\\`") + "`";
}

export function fieldPath(...segments: string[]): string {
  return segments.map(quoteSegment).join(".");
}

export interface Doc {
  /** documents/ より後ろのパス */
  path: string;
  id: string;
  data: Record<string, unknown>;
  updateTime: string;
}

interface RawDoc {
  name: string;
  fields?: Fields;
  updateTime: string;
}

export class FirestoreError extends Error {
  constructor(
    readonly httpStatus: number,
    readonly status: string,
  ) {
    super(`firestore ${httpStatus} ${status}`);
    this.name = "FirestoreError";
  }
}

export type Write = Record<string, unknown>;

/** 1回の commit にまとめる書き込みの数。Workers の外部通信の回数の上限に当たりにくいよう、まとめて送る */
export const COMMIT_BATCH = 400;

/** 1つのフィールドへの書き込み。path は区切り済みのセグメント列 */
export type FieldUpdate = [segments: string[], value: unknown];

export interface StructuredQuery {
  from: { collectionId: string }[];
  where?: unknown;
  limit?: number;
  select?: { fields: { fieldPath: string }[] };
}

export class Firestore {
  /** projects/{p}/databases/(default)/documents */
  readonly root: string;

  constructor(
    projectId: string,
    private readonly getToken: () => Promise<string>,
    /** 既定は本番。テストではエミュレータ（http://127.0.0.1:8080/v1）を渡す */
    private readonly baseUrl = "https://firestore.googleapis.com/v1",
    private readonly fetcher: typeof fetch = (input, init) => fetch(input, init),
    /** やり直しの前の待ち。テストでは待たずに済むものに差し替える */
    private readonly sleep: (ms: number) => Promise<void> = (ms) => new Promise((resolve) => setTimeout(resolve, ms)),
  ) {
    this.root = `projects/${projectId}/databases/(default)/documents`;
  }

  name(path: string): string {
    return `${this.root}/${path}`;
  }

  private async call(method: string, url: string, body?: unknown): Promise<unknown> {
    const res = await this.fetcher(url, {
      method,
      headers: {
        authorization: `Bearer ${await this.getToken()}`,
        ...(body === undefined ? {} : { "content-type": "application/json" }),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    if (!res.ok) {
      let status = "UNKNOWN";
      try {
        const err = await res.json<{ error?: { status?: string } } | { error?: { status?: string } }[]>();
        status = (Array.isArray(err) ? err[0]?.error?.status : err.error?.status) ?? status;
      } catch {
        // 本文が JSON でなければ status は UNKNOWN のまま
      }
      throw new FirestoreError(res.status, status);
    }
    return res.status === 204 ? null : res.json();
  }

  private toDoc(raw: RawDoc): Doc {
    const path = raw.name.slice(this.root.length + 1);
    return { path, id: path.slice(path.lastIndexOf("/") + 1), data: decodeFields(raw.fields ?? {}), updateTime: raw.updateTime };
  }

  /** ドキュメントを1件読む。無ければ null */
  async get(path: string, transaction?: string): Promise<Doc | null> {
    if (transaction) {
      // トランザクション内の読み取りは batchGet で行う（GET + transaction はエミュレータが応答しない）
      const rows = (await this.call("POST", `${this.baseUrl}/${this.root}:batchGet`, {
        documents: [this.name(path)],
        transaction,
      })) as { found?: RawDoc }[];
      const found = rows.find((r) => r.found)?.found;
      return found ? this.toDoc(found) : null;
    }
    try {
      const raw = (await this.call("GET", `${this.baseUrl}/${this.name(path)}`)) as RawDoc;
      return this.toDoc(raw);
    } catch (e) {
      if (e instanceof FirestoreError && e.httpStatus === 404) return null;
      throw e;
    }
  }

  /** parentPath の下で構造化クエリを実行する（"" はルート） */
  async runQuery(parentPath: string, query: StructuredQuery): Promise<Doc[]> {
    const parent = parentPath ? this.name(parentPath) : this.root;
    const rows = (await this.call("POST", `${this.baseUrl}/${parent}:runQuery`, {
      structuredQuery: query,
    })) as { document?: RawDoc }[];
    return rows.filter((r) => r.document).map((r) => this.toDoc(r.document!));
  }

  /** コレクションのドキュメント ID を順に返す */
  async listIds(collectionPath: string, pageSize = 300): Promise<string[]> {
    const ids: string[] = [];
    let pageToken = "";
    do {
      const params = new URLSearchParams({ pageSize: String(pageSize) });
      if (pageToken) params.set("pageToken", pageToken);
      const body = (await this.call("GET", `${this.baseUrl}/${this.name(collectionPath)}?${params.toString()}`)) as {
        documents?: RawDoc[];
        nextPageToken?: string;
      };
      for (const d of body.documents ?? []) ids.push(this.toDoc(d).id);
      pageToken = body.nextPageToken ?? "";
    } while (pageToken);
    return ids;
  }

  async beginTransaction(): Promise<string> {
    const body = (await this.call("POST", `${this.baseUrl}/${this.root}:beginTransaction`, {
      options: { readWrite: {} },
    })) as { transaction: string };
    return body.transaction;
  }

  async rollback(transaction: string): Promise<void> {
    await this.call("POST", `${this.baseUrl}/${this.root}:rollback`, { transaction });
  }

  async commit(writes: Write[], transaction?: string): Promise<void> {
    if (writes.length === 0 && !transaction) return;
    await this.call("POST", `${this.baseUrl}/${this.root}:commit`, { writes, ...(transaction ? { transaction } : {}) });
  }

  /** 件数の多い書き込みを、COMMIT_BATCH 件ずつに分けて送る。全体は1つのトランザクションにならない */
  async commitInBatches(writes: Write[]): Promise<void> {
    for (let i = 0; i < writes.length; i += COMMIT_BATCH) await this.commit(writes.slice(i, i + COMMIT_BATCH));
  }

  // ----- 書き込みの組み立て -----

  /**
   * ドキュメント全体を書く。値に SERVER_TIME を入れたフィールドはサーバー時刻になる。
   * mustNotExist なら、既にあるとき失敗する。
   */
  set(path: string, data: Record<string, unknown>, opts: { mustNotExist?: boolean } = {}): Write {
    const fields: Record<string, unknown> = {};
    const transforms: unknown[] = [];
    for (const [k, v] of Object.entries(data)) {
      if (v === SERVER_TIME) transforms.push({ fieldPath: quoteSegment(k), setToServerValue: "REQUEST_TIME" });
      else fields[k] = v;
    }
    return {
      update: { name: this.name(path), fields: encodeFields(fields) },
      ...(transforms.length ? { updateTransforms: transforms } : {}),
      ...(opts.mustNotExist ? { currentDocument: { exists: false } } : {}),
    };
  }

  /** 指定したフィールドだけを書き換える。ドキュメントが無ければ失敗する */
  update(path: string, updates: FieldUpdate[]): Write {
    const fields: Fields = {};
    const mask: string[] = [];
    const transforms: unknown[] = [];
    for (const [segments, value] of updates) {
      const fp = fieldPath(...segments);
      if (value === SERVER_TIME) {
        transforms.push({ fieldPath: fp, setToServerValue: "REQUEST_TIME" });
        continue;
      }
      if (value instanceof ArrayUnion) {
        transforms.push({ fieldPath: fp, appendMissingElements: { values: value.values.map(encodeValue) } });
        continue;
      }
      mask.push(fp);
      // ネストしたフィールドは mapValue を入れ子にして書く
      let target = fields;
      segments.forEach((seg, i) => {
        if (i === segments.length - 1) {
          target[seg] = encodeValue(value);
        } else {
          const existing = target[seg];
          if (!existing || !("mapValue" in existing)) target[seg] = { mapValue: { fields: {} } };
          const map = target[seg] as { mapValue: { fields: Fields } };
          target = map.mapValue.fields;
        }
      });
    }
    return {
      update: { name: this.name(path), fields },
      updateMask: { fieldPaths: mask },
      ...(transforms.length ? { updateTransforms: transforms } : {}),
      currentDocument: { exists: true },
    };
  }

  delete(path: string): Write {
    return { delete: this.name(path) };
  }

  /**
   * 読み書きトランザクション。fn は読み取りに transaction を渡し、書き込みと結果を返す。
   * 競合（ABORTED）なら、少し待って最初からやり直す。ぶつかった相手と同時にやり直してまたぶつからないよう、
   * 待ち時間は毎回ばらつかせ、上限をだんだん延ばす（200、400、800、1600ミリ秒）。
   * fn が投げた例外はロールバックして投げ直す。
   */
  async runTransaction<T>(fn: (tx: string) => Promise<{ writes: Write[]; result: T }>): Promise<T> {
    for (let attempt = 0; ; attempt++) {
      const tx = await this.beginTransaction();
      try {
        const { writes, result } = await fn(tx);
        await this.commit(writes, tx);
        return result;
      } catch (e) {
        await this.rollback(tx).catch(() => undefined);
        const retryable = e instanceof FirestoreError && e.status === "ABORTED";
        if (retryable && attempt < 4) {
          await this.sleep(Math.random() * 200 * 2 ** attempt);
          continue;
        }
        throw e;
      }
    }
  }
}

// ----- クエリの組み立て -----

export function fieldFilter(path: string, op: string, value: unknown): unknown {
  return { fieldFilter: { field: { fieldPath: path }, op, value: encodeValue(value) } };
}

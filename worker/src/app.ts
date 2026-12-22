/**
 * エンドポイントの処理本体（設計書12章）。外部とのやり取り（Firestore、IDトークン検証、FCM）は Deps で受け取り、
 * テストではエミュレータや偽物に差し替える。
 *
 * ログには IDトークン、招待コード、TODO やカテゴリの中身を出さない。エラーは describeForLog を通して記録する。
 */
import { describeForLog } from "./errors";
import { ArrayUnion, type Doc, Firestore, FirestoreError, SERVER_TIME, fieldFilter, type Write } from "./firestore";
import { HttpError, json, parseDocId, parseInstallationId, parseNickname, readJsonObject } from "./http";
import type { VerifiedUser } from "./jwt";

export interface Deps {
  fs: Firestore;
  verifyIdToken(token: string): Promise<VerifiedUser | null>;
  /** 家族のトピックへ「更新あり」を送る。sender は送信元端末の Firebase インストール ID */
  sendFamilyUpdate(familyId: string, sender: string | null): Promise<void>;
  /** 家族の作成と招待コードの発行ができるメールアドレス（小文字） */
  allowedEmails: ReadonlySet<string>;
  now(): Date;
}

/** 家族を作ったときに入れるカテゴリ。この順に並べる（設計書6章） */
export const PRESET_CATEGORY_NAMES = ["🛒買物", "🏠家事", "📌その他"];
export const INVITE_TTL_MS = 24 * 60 * 60 * 1000;
/** カテゴリの削除で1回に移す TODO の数。Workers の呼び出し回数の上限に当たりにくいよう、まとめて移す */
const MOVE_BATCH = 400;
/** 削除の印を付けてから物理削除するまで。端末が全件を取り直す25日より長くする（設計書11章） */
export const PURGE_DELETED_AFTER_MS = 30 * 24 * 60 * 60 * 1000;
/** 完了してから物理削除するまで。これも25日より長くする（設計書11章） */
export const PURGE_DONE_AFTER_MS = 90 * 24 * 60 * 60 * 1000;
/** 招待コードの文字。読み違えやすい I・O・0・1 は使わない（32種 × 10桁 = 50ビット） */
export const INVITE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
export const INVITE_LENGTH = 10;

export function parseAllowedEmails(value: string | undefined): Set<string> {
  return new Set(
    (value ?? "")
      .split(",")
      .map((s) => s.trim().toLowerCase())
      .filter((s) => s.length > 0),
  );
}

// ---------------------------------------------------------------------------
// 共通
// ---------------------------------------------------------------------------

function randomString(alphabet: string, length: number): string {
  // alphabet の長さが 256 の約数でなくても偏らないよう、範囲外の値は捨てる
  const limit = 256 - (256 % alphabet.length);
  let out = "";
  while (out.length < length) {
    const buf = new Uint8Array(length * 2);
    crypto.getRandomValues(buf);
    for (const b of buf) {
      if (b < limit && out.length < length) out += alphabet[b % alphabet.length];
    }
  }
  return out;
}

const ID_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
export const newDocId = (): string => randomString(ID_ALPHABET, 20);
export const newInviteCode = (): string => randomString(INVITE_ALPHABET, INVITE_LENGTH);

/** 入力された招待コードを正規化する（空白・ハイフンを除き大文字に） */
export function normalizeInviteCode(value: unknown): string {
  if (typeof value !== "string") throw new HttpError(400, "invalid_code");
  const code = value.replace(/[\s-]/g, "").toUpperCase();
  if (code.length !== INVITE_LENGTH || [...code].some((c) => !INVITE_ALPHABET.includes(c))) {
    throw new HttpError(400, "invalid_code");
  }
  return code;
}

function memberUids(family: Doc | null): string[] {
  const v = family?.data.memberUids;
  return Array.isArray(v) ? v.filter((x): x is string => typeof x === "string") : [];
}

/**
 * uid が所属する家族の ID。users/{uid} の familyId と、家族の memberUids の両方で確かめる。
 * 所属していなければ null。tx を渡すとトランザクション内で読む
 */
async function familyOf(deps: Deps, uid: string, tx?: string): Promise<string | null> {
  const user = await deps.fs.get(`users/${uid}`, tx);
  const familyId = user?.data.familyId;
  if (typeof familyId !== "string" || familyId === "") return null;
  const family = await deps.fs.get(`families/${familyId}`, tx);
  return memberUids(family).includes(uid) ? familyId : null;
}

async function requireUser(request: Request, deps: Deps): Promise<VerifiedUser> {
  const m = /^Bearer\s+(\S+)$/.exec(request.headers.get("authorization") ?? "");
  if (!m) throw new HttpError(401, "unauthenticated");
  const user = await deps.verifyIdToken(m[1]!);
  if (!user) throw new HttpError(401, "unauthenticated");
  return user;
}

/**
 * 許可リストにある Google アカウントか（設計書12章）。
 * 照合するのは、Google でサインインし、確認済みのメールアドレスだけ
 */
function isAllowed(user: VerifiedUser, deps: Deps): boolean {
  return (
    user.signInProvider === "google.com" &&
    user.emailVerified &&
    !!user.email &&
    deps.allowedEmails.has(user.email.toLowerCase())
  );
}

/** 呼び出し元が所属する家族の ID。所属していなければ 403 */
async function requireFamily(deps: Deps, uid: string): Promise<string> {
  const familyId = await familyOf(deps, uid);
  if (!familyId) throw new HttpError(403, "not_member");
  return familyId;
}

// ---------------------------------------------------------------------------
// エンドポイント
// ---------------------------------------------------------------------------

/** POST /notify  { installationId? } */
async function notify(request: Request, deps: Deps): Promise<Response> {
  const user = await requireUser(request, deps);
  const body = await readJsonObject(request);
  const sender = parseInstallationId(body.installationId);
  const familyId = await requireFamily(deps, user.uid);
  await deps.sendFamilyUpdate(familyId, sender);
  return json({ ok: true });
}

/** POST /families/create  { nickname }  → { familyId } */
async function createFamily(request: Request, deps: Deps): Promise<Response> {
  const user = await requireUser(request, deps);
  if (!isAllowed(user, deps)) throw new HttpError(403, "not_allowed");
  const body = await readJsonObject(request);
  const nickname = parseNickname(body.nickname);
  const familyId = newDocId();
  const { fs } = deps;

  await fs.runTransaction(async (tx) => {
    if (await familyOf(deps, user.uid, tx)) throw new HttpError(409, "already_member");
    const writes: Write[] = [
      fs.set(
        `families/${familyId}`,
        { memberUids: [user.uid], memberNames: { [user.uid]: nickname }, changedAt: SERVER_TIME },
        { mustNotExist: true },
      ),
      ...PRESET_CATEGORY_NAMES.map((name, order) =>
        fs.set(
          `families/${familyId}/categories/${newDocId()}`,
          { name, order, deleting: false, createdBy: user.uid, createdAt: SERVER_TIME, updatedAt: SERVER_TIME },
          { mustNotExist: true },
        ),
      ),
      fs.set(`users/${user.uid}`, { familyId }),
    ];
    return { writes, result: null };
  });
  return json({ familyId });
}

/** POST /invite  → { code, expiresAt } */
async function invite(request: Request, deps: Deps): Promise<Response> {
  const user = await requireUser(request, deps);
  const familyId = await requireFamily(deps, user.uid);
  // 誤操作で発行しないよう、メンバーでも許可リストにある人だけに限る（設計書2章）
  if (!isAllowed(user, deps)) throw new HttpError(403, "invite_not_allowed");
  const expiresAt = new Date(deps.now().getTime() + INVITE_TTL_MS);
  for (let attempt = 0; attempt < 3; attempt++) {
    const code = newInviteCode();
    try {
      await deps.fs.commit([
        deps.fs.set(
          `invites/${code}`,
          { familyId, createdBy: user.uid, expiresAt, usedBy: null, usedAt: null },
          { mustNotExist: true },
        ),
      ]);
      return json({ code, expiresAt: expiresAt.toISOString() });
    } catch (e) {
      // 同じコードが既にあった（ごくまれ）ときだけ作り直す
      const collided = e instanceof FirestoreError && (e.status === "ALREADY_EXISTS" || e.status === "FAILED_PRECONDITION");
      if (!collided) throw e;
    }
  }
  throw new HttpError(503, "try_again");
}

/** POST /join  { code, nickname }  → { familyId } */
async function join(request: Request, deps: Deps): Promise<Response> {
  const user = await requireUser(request, deps);
  const body = await readJsonObject(request);
  const code = normalizeInviteCode(body.code);
  const nickname = parseNickname(body.nickname);
  const { fs } = deps;
  const now = deps.now();

  // コードの確認、使用済みの記録、メンバー追加を1つのトランザクションで行う（設計書12章）
  const result = await fs.runTransaction(async (tx) => {
    const inv = await fs.get(`invites/${code}`, tx);
    if (!inv) throw new HttpError(404, "invalid_code");
    const familyId = inv.data.familyId;
    if (typeof familyId !== "string") throw new HttpError(404, "invalid_code");

    const current = await familyOf(deps, user.uid, tx);
    if (current === familyId) return { writes: [], result: { familyId, joined: false } };
    if (current) throw new HttpError(409, "already_member");

    if (inv.data.usedBy !== null && inv.data.usedBy !== undefined) throw new HttpError(410, "code_used");
    const expiresAt = inv.data.expiresAt;
    if (!(expiresAt instanceof Date) || expiresAt.getTime() <= now.getTime()) {
      throw new HttpError(410, "code_expired");
    }
    const family = await fs.get(`families/${familyId}`, tx);
    if (!family) throw new HttpError(404, "invalid_code");

    const writes: Write[] = [
      fs.update(`invites/${code}`, [
        [["usedBy"], user.uid],
        [["usedAt"], SERVER_TIME],
      ]),
      fs.update(`families/${familyId}`, [
        [["memberUids"], new ArrayUnion([user.uid])],
        [["memberNames", user.uid], nickname],
        [["changedAt"], SERVER_TIME],
      ]),
      fs.set(`users/${user.uid}`, { familyId }),
    ];
    return { writes, result: { familyId, joined: true } };
  });

  // メンバー一覧が変わったことを家族の端末へ知らせる
  if (result.joined) await deps.sendFamilyUpdate(result.familyId, null);
  return json({ familyId: result.familyId });
}

/** POST /categories/delete  { categoryId, moveToCategoryId, installationId? }（設計書12章「カテゴリの削除手順」） */
async function deleteCategory(request: Request, deps: Deps): Promise<Response> {
  const user = await requireUser(request, deps);
  const body = await readJsonObject(request);
  const categoryId = parseDocId(body.categoryId, "invalid_category");
  const moveTo = parseDocId(body.moveToCategoryId, "invalid_destination");
  const sender = parseInstallationId(body.installationId);
  if (moveTo === categoryId) throw new HttpError(400, "invalid_destination");
  const familyId = await requireFamily(deps, user.uid);
  const { fs } = deps;
  const categories = `families/${familyId}/categories`;

  /** 移動先が存在し、削除中でないことを確かめる。トランザクション内で読むので、書き込むまでに変わればやり直しになる */
  const requireDestination = async (tx: string) => {
    const dest = await fs.get(`${categories}/${moveTo}`, tx);
    if (!dest || dest.data.deleting === true) throw new HttpError(400, "invalid_destination");
  };

  // 1と2は1つのトランザクションで行う。2人が互いのカテゴリを移動先にして同時に削除しても、片方だけが通る
  const found = await fs.runTransaction(async (tx) => {
    // 1. 確認。対象がもう無ければ、前回の呼び出しで削除まで済んでいる
    const target = await fs.get(`${categories}/${categoryId}`, tx);
    if (!target) return { writes: [], result: false };
    await requireDestination(tx);
    // 2. 削除中の印。以後、ルールによりこのカテゴリへの追加・移動は拒否される。
    //    途中で失敗しても、どの端末も次の取得で「削除を再開」を出せるよう、changedAt も進める
    const writes =
      target.data.deleting === true
        ? []
        : [
            fs.update(`${categories}/${categoryId}`, [
              [["deleting"], true],
              [["updatedAt"], SERVER_TIME],
            ]),
            fs.update(`families/${familyId}`, [[["changedAt"], SERVER_TIME]]),
          ];
    return { writes, result: true };
  });
  if (!found) return json({ ok: true, alreadyDeleted: true });

  // 3. 完了済・削除済みも含め、すべての TODO を移動先へ。updatedAt も更新して差分取得に載せる。
  //    途中で移動先も削除され始めたら止める（消えたカテゴリに TODO を残さない）。別の移動先を選べば再開できる
  for (;;) {
    const todos = await fs.runQuery(`families/${familyId}`, {
      from: [{ collectionId: "todos" }],
      where: fieldFilter("categoryId", "EQUAL", categoryId),
      select: { fields: [{ fieldPath: "categoryId" }] },
      limit: MOVE_BATCH,
    });
    if (todos.length === 0) break;
    await fs.runTransaction(async (tx) => {
      await requireDestination(tx);
      const writes = todos.map((t) =>
        fs.update(t.path, [
          [["categoryId"], moveTo],
          [["updatedAt"], SERVER_TIME],
        ]),
      );
      return { writes, result: null };
    });
  }

  // 4. カテゴリを消し、changedAt を更新してから通知する
  await fs.commit([
    fs.delete(`${categories}/${categoryId}`),
    fs.update(`families/${familyId}`, [[["changedAt"], SERVER_TIME]]),
  ]);
  await deps.sendFamilyUpdate(familyId, sender);
  return json({ ok: true });
}

const routes: Record<string, (request: Request, deps: Deps) => Promise<Response>> = {
  "/notify": notify,
  "/families/create": createFamily,
  "/join": join,
  "/invite": invite,
  "/categories/delete": deleteCategory,
};

export async function handleRequest(request: Request, deps: Deps): Promise<Response> {
  const { pathname } = new URL(request.url);
  const handler = routes[pathname];
  if (!handler) return json({ error: "not_found" }, 404);
  if (request.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  try {
    return await handler(request, deps);
  } catch (e) {
    if (e instanceof HttpError) return json({ error: e.code }, e.status);
    console.error(`unhandled error at ${pathname}: ${describeForLog(e)}`);
    return json({ error: "internal" }, 500);
  }
}

// ---------------------------------------------------------------------------
// 定期実行: 削除から30日、完了から90日を過ぎた TODO の物理削除
// ---------------------------------------------------------------------------

/** 消した件数を返す */
export async function purgeOldTodos(deps: Deps): Promise<number> {
  let purged = 0;
  for (const familyId of await deps.fs.listIds("families")) {
    // deletedAt は削除の印と同時にしか書けない（ルール）ので、deletedAt だけで絞れる
    purged += await purgeTodosBefore(deps, familyId, "deletedAt", PURGE_DELETED_AFTER_MS, (d) => d.data.deleted === true);
    // 削除の印があるものは、完了が古くても上の30日に任せる（コンソールで戻せる期間を縮めない）
    purged += await purgeTodosBefore(
      deps,
      familyId,
      "doneAt",
      PURGE_DONE_AFTER_MS,
      (d) => d.data.done === true && d.data.deleted !== true,
    );
  }
  return purged;
}

/**
 * 時刻の項目 field が ageMs より前で、shouldPurge を満たす TODO を消し、件数を返す。
 * 1つの項目だけで絞るので、自動の単一フィールドインデックスで足りる（設計書12章）
 */
async function purgeTodosBefore(
  deps: Deps,
  familyId: string,
  field: "deletedAt" | "doneAt",
  ageMs: number,
  shouldPurge: (doc: Doc) => boolean,
): Promise<number> {
  const { fs } = deps;
  const docs = await fs.runQuery(`families/${familyId}`, {
    from: [{ collectionId: "todos" }],
    where: fieldFilter(field, "LESS_THAN", new Date(deps.now().getTime() - ageMs)),
    select: { fields: [{ fieldPath: "deleted" }, { fieldPath: "done" }] },
  });
  // 削除の直前に印を確かめ、読んだ後に書き換わっていたら消さない
  const writes = docs
    .filter(shouldPurge)
    .map((d) => ({ ...fs.delete(d.path), currentDocument: { updateTime: d.updateTime } }));
  for (let i = 0; i < writes.length; i += 400) {
    await fs.commit(writes.slice(i, i + 400));
  }
  return writes.length;
}

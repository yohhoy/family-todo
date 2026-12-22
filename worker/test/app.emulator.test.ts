/**
 * Firestore エミュレータに対してエンドポイントを動かすテスト。
 * `npm run test:emulator` で実行する（エミュレータが FIRESTORE_EMULATOR_HOST を設定する）。
 */
import { beforeEach, describe, expect, it } from "vitest";
import { type Deps, handleRequest, purgeOldTodos } from "../src/app";
import { Firestore, SERVER_TIME } from "../src/firestore";
import type { VerifiedUser } from "../src/jwt";

// vitest は Node.js で動く（tsconfig は Workers の型だけを読むので、process の型は自前で書く）
const HOST = (globalThis as { process?: { env: Record<string, string | undefined> } }).process?.env.FIRESTORE_EMULATOR_HOST;
const PROJECT = "demo-family-todo";

const users: Record<string, VerifiedUser> = {
  alice: { uid: "alice", email: "Alice@example.com", emailVerified: true, signInProvider: "google.com" },
  bob: { uid: "bob", email: "bob@example.com", emailVerified: true, signInProvider: "google.com" },
  carol: { uid: "9carol", email: "carol@example.com", emailVerified: true, signInProvider: "google.com" },
  // 許可リストのアドレスでも、Google 以外や未確認のアドレスは通さない
  mallory: { uid: "mallory", email: "alice@example.com", emailVerified: true, signInProvider: "password" },
  eve: { uid: "eve", email: "alice@example.com", emailVerified: false, signInProvider: "google.com" },
};

describe.skipIf(!HOST)("endpoints on the Firestore emulator", () => {
  // エミュレータは "Bearer owner" でルールを通さずに読み書きできる（サービスアカウント相当）
  const fs = new Firestore(PROJECT, async () => "owner", `http://${HOST}/v1`);
  let sent: { familyId: string; sender: string | null }[];
  let now: Date;
  let deps: Deps;

  async function call(path: string, who: keyof typeof users | null, body: unknown = {}) {
    const res = await handleRequest(
      new Request(`https://worker.test${path}`, {
        method: "POST",
        headers: who ? { authorization: `Bearer token-${who}` } : {},
        body: JSON.stringify(body),
      }),
      deps,
    );
    return { status: res.status, body: await res.json<Record<string, unknown>>() };
  }

  beforeEach(async () => {
    await fetch(`http://${HOST}/emulator/v1/projects/${PROJECT}/databases/(default)/documents`, { method: "DELETE" });
    sent = [];
    now = new Date();
    deps = {
      fs,
      verifyIdToken: async (t) => users[t.replace(/^token-/, "")] ?? null,
      sendFamilyUpdate: async (familyId, sender) => {
        sent.push({ familyId, sender });
      },
      allowedEmails: new Set(["alice@example.com"]),
      now: () => now,
    };
  });

  async function createFamily(): Promise<string> {
    const r = await call("/families/create", "alice", { nickname: "ママ" });
    expect(r.status).toBe(200);
    return r.body.familyId as string;
  }

  async function invite(): Promise<string> {
    const r = await call("/invite", "alice");
    expect(r.status).toBe(200);
    return r.body.code as string;
  }

  it("rejects missing or invalid tokens, unknown paths and GET", async () => {
    expect((await call("/notify", null)).status).toBe(401);
    const withAuth = (authorization: string) =>
      handleRequest(new Request("https://worker.test/notify", { method: "POST", headers: { authorization } }), deps);
    expect((await withAuth("Bearer token-nobody")).status).toBe(401); // 検証で null になるトークン
    expect((await withAuth("Basic abc")).status).toBe(401);
    expect((await withAuth("Bearer")).status).toBe(401);
    expect((await call("/nope", "alice")).status).toBe(404);
    const res = await handleRequest(new Request("https://worker.test/notify"), deps);
    expect(res.status).toBe(405);
  });

  it("creates a family with the preset categories and users doc", async () => {
    const familyId = await createFamily();
    const family = await fs.get(`families/${familyId}`);
    expect(family?.data.memberUids).toEqual(["alice"]);
    expect(family?.data.memberNames).toEqual({ alice: "ママ" });
    expect(family?.data.changedAt).toBeInstanceOf(Date);
    expect((await fs.get("users/alice"))?.data.familyId).toBe(familyId);
    const cats = await fs.runQuery(`families/${familyId}`, { from: [{ collectionId: "categories" }] });
    // ID はランダムで、返る順も決まらないので、order で並べてから比べる
    expect(cats.map((c) => c.data).sort((a, b) => Number(a.order) - Number(b.order))).toEqual(
      ["🛒買物", "🏠家事", "📌その他"].map((name, order): unknown =>
        expect.objectContaining({ name, order, deleting: false, createdBy: "alice" }),
      ),
    );
  });

  it("allows only listed, verified Google accounts to create a family", async () => {
    expect((await call("/families/create", "bob", { nickname: "x" })).body).toEqual({ error: "not_allowed" });
    expect((await call("/families/create", "mallory", { nickname: "x" })).status).toBe(403);
    expect((await call("/families/create", "eve", { nickname: "x" })).status).toBe(403);
    expect((await call("/families/create", "alice", { nickname: "" })).body).toEqual({ error: "invalid_nickname" });
  });

  it("refuses to create a second family for a member", async () => {
    await createFamily();
    expect((await call("/families/create", "alice", { nickname: "ママ" })).body).toEqual({ error: "already_member" });
  });

  it("joins with an invite code once, and notifies the family", async () => {
    const familyId = await createFamily();
    const code = await invite();
    const inv = await fs.get(`invites/${code}`);
    expect(inv?.data.familyId).toBe(familyId);
    expect((inv?.data.expiresAt as Date).getTime() - now.getTime()).toBe(24 * 3600 * 1000);

    // 小文字・ハイフン付きでも受け付ける。uid が数字で始まってもニックネームを書ける
    const r = await call("/join", "carol", { code: `${code.slice(0, 5).toLowerCase()}-${code.slice(5)}`, nickname: "むすめ" });
    expect(r).toEqual({ status: 200, body: { familyId } });
    const family = await fs.get(`families/${familyId}`);
    expect(family?.data.memberUids).toEqual(["alice", "9carol"]);
    expect(family?.data.memberNames).toEqual({ alice: "ママ", "9carol": "むすめ" });
    expect((await fs.get("users/9carol"))?.data.familyId).toBe(familyId);
    expect((await fs.get(`invites/${code}`))?.data.usedBy).toBe("9carol");
    expect(sent).toEqual([{ familyId, sender: null }]);

    // 同じコードは2回目に拒否される
    expect((await call("/join", "bob", { code, nickname: "パパ" })).body).toEqual({ error: "code_used" });
    // 参加済みの人がもう一度呼んでも成功し、コードは消費しない
    expect((await call("/join", "carol", { code, nickname: "むすめ" })).status).toBe(200);
  });

  it("rejects expired and unknown codes, and members of another family", async () => {
    await createFamily();
    const code = await invite();
    now = new Date(now.getTime() + 24 * 3600 * 1000 + 1);
    expect((await call("/join", "bob", { code, nickname: "パパ" })).body).toEqual({ error: "code_expired" });
    expect((await call("/join", "bob", { code: "ABCDEFGHJK", nickname: "パパ" })).body).toEqual({ error: "invalid_code" });
    // 自分の家族のコードなら、期限切れでも参加済みとして成功する
    expect((await call("/join", "alice", { code, nickname: "ママ" })).status).toBe(200);

    // 別の家族のメンバーは参加できない
    await fs.commit([fs.set("families/other", { memberUids: ["bob"], memberNames: { bob: "b" } }), fs.set("users/bob", { familyId: "other" })]);
    now = new Date();
    const code2 = await invite();
    expect((await call("/join", "bob", { code: code2, nickname: "パパ" })).body).toEqual({ error: "already_member" });
  });

  // エミュレータは競合したトランザクションを約2秒待たせてから打ち切るので、時間に余裕を持たせる
  it("lets only one of two people use the same code at the same time", { timeout: 60_000 }, async () => {
    const familyId = await createFamily();
    const code = await invite();
    const results = await Promise.all([
      call("/join", "bob", { code, nickname: "パパ" }),
      call("/join", "carol", { code, nickname: "むすめ" }),
    ]);
    expect(results.map((r) => r.status).sort()).toEqual([200, 410]);
    expect(results.find((r) => r.status === 410)?.body).toEqual({ error: "code_used" });
    // 断られた人は、家族にも users にも書かれない
    const winner = results[0].status === 200 ? "bob" : "9carol";
    const loser = winner === "bob" ? "9carol" : "bob";
    const family = await fs.get(`families/${familyId}`);
    expect(family?.data.memberUids).toEqual(["alice", winner]);
    expect(Object.keys(family?.data.memberNames as object).sort()).toEqual(["alice", winner].sort());
    expect((await fs.get(`invites/${code}`))?.data.usedBy).toBe(winner);
    expect(await fs.get(`users/${loser}`)).toBeNull();
  });

  it("only members can invite and notify; notify carries the sender", async () => {
    const familyId = await createFamily();
    expect((await call("/invite", "bob")).body).toEqual({ error: "not_member" });
    expect((await call("/notify", "bob")).status).toBe(403);
    expect((await call("/notify", "alice", { installationId: "fid-123" })).body).toEqual({ ok: true });
    expect(sent).toEqual([{ familyId, sender: "fid-123" }]);
    expect((await call("/notify", "alice", { installationId: "bad id!" })).status).toBe(400);

    // コンソールで memberUids から外された人は、users に familyId が残っていても拒否される
    await fs.commit([fs.update(`families/${familyId}`, [[["memberUids"], []]])]);
    expect((await call("/notify", "alice")).status).toBe(403);
  });

  it("lets only listed, verified Google accounts in the family issue invite codes", async () => {
    const familyId = await createFamily();
    // 家族のメンバーでも、許可リストにない人と、Google 以外や未確認のアドレスの人は発行できない
    const members = ["bob", "mallory", "eve"] as const;
    await fs.commit([
      fs.update(`families/${familyId}`, [[["memberUids"], ["alice", ...members]]]),
      ...members.map((uid) => fs.set(`users/${uid}`, { familyId })),
    ]);
    for (const who of members) {
      expect(await call("/invite", who)).toEqual({ status: 403, body: { error: "invite_not_allowed" } });
    }
    expect(await fs.listIds("invites")).toEqual([]);

    // 家族を作った本人でなくても、許可リストにあれば発行できる
    deps.allowedEmails = new Set(["alice@example.com", "bob@example.com"]);
    expect((await call("/invite", "bob")).status).toBe(200);
  });

  it("deletes a category after moving every todo, and can resume", async () => {
    const familyId = await createFamily();
    const cats = `families/${familyId}/categories`;
    const todos = `families/${familyId}/todos`;
    const base = { createdBy: "alice", createdAt: SERVER_TIME, updatedAt: new Date(0), title: "t", done: false, order: 0 };
    await fs.commit([
      fs.set(`${cats}/shop`, { name: "🛒 買い物", order: 1, deleting: false }),
      fs.set(`${cats}/home`, { name: "家", order: 2, deleting: false }),
      fs.set(`${todos}/a`, { ...base, categoryId: "shop" }),
      fs.set(`${todos}/b`, { ...base, categoryId: "shop", done: true }),
      fs.set(`${todos}/c`, { ...base, categoryId: "shop", deleted: true }),
      fs.set(`${todos}/d`, { ...base, categoryId: "home" }),
    ]);
    const before = (await fs.get(`families/${familyId}`))?.data.changedAt as Date;

    expect((await call("/categories/delete", "alice", { categoryId: "shop", moveToCategoryId: "shop" })).status).toBe(400);
    expect((await call("/categories/delete", "alice", { categoryId: "shop", moveToCategoryId: "nope" })).body).toEqual({
      error: "invalid_destination",
    });

    const r = await call("/categories/delete", "alice", { categoryId: "shop", moveToCategoryId: "home", installationId: "fid-1" });
    expect(r.body).toEqual({ ok: true });
    expect(await fs.get(`${cats}/shop`)).toBeNull();
    for (const id of ["a", "b", "c", "d"]) {
      const t = await fs.get(`${todos}/${id}`);
      expect(t?.data.categoryId).toBe("home");
    }
    // 移したものは updatedAt が進み、差分取得に現れる
    expect(((await fs.get(`${todos}/a`))?.data.updatedAt as Date).getTime()).toBeGreaterThan(0);
    expect(((await fs.get(`${todos}/d`))?.data.updatedAt as Date).getTime()).toBe(0);
    expect(((await fs.get(`families/${familyId}`))?.data.changedAt as Date).getTime()).toBeGreaterThan(before.getTime());
    expect(sent).toEqual([{ familyId, sender: "fid-1" }]);

    // 途中で止まった（deleting が true のまま）カテゴリも、同じ呼び出しで続きから消せる
    await fs.commit([fs.set(`${cats}/stuck`, { name: "x", order: 3, deleting: true }), fs.set(`${todos}/e`, { ...base, categoryId: "stuck" })]);
    expect((await call("/categories/delete", "alice", { categoryId: "stuck", moveToCategoryId: "home" })).body).toEqual({ ok: true });
    expect((await fs.get(`${todos}/e`))?.data.categoryId).toBe("home");
    // 済んだあとにもう一度呼んでも成功する
    expect((await call("/categories/delete", "alice", { categoryId: "stuck", moveToCategoryId: "home" })).body).toEqual({
      ok: true,
      alreadyDeleted: true,
    });
    // 削除中のカテゴリへは移せない
    await fs.commit([fs.set(`${cats}/gone`, { name: "y", order: 4, deleting: true })]);
    expect((await call("/categories/delete", "alice", { categoryId: "home", moveToCategoryId: "gone" })).status).toBe(400);
  });

  it("leaves a half-deleted category visible to every device so it can be resumed", async () => {
    const familyId = await createFamily();
    const shop = `families/${familyId}/categories/shop`;
    await fs.commit([
      fs.set(shop, { name: "買い物", order: 1, deleting: false }),
      fs.set(`families/${familyId}/categories/home`, { name: "家", order: 2, deleting: false }),
    ]);
    const changedAt = async () => ((await fs.get(`families/${familyId}`))?.data.changedAt as Date).getTime();
    const before = await changedAt();
    // 削除中の印を付けたあと、TODO を移すところで失敗させる
    const broken = new Firestore(PROJECT, async () => "owner", `http://${HOST}/v1`);
    broken.runQuery = async () => {
      throw new Error("unavailable");
    };
    deps = { ...deps, fs: broken };
    expect((await call("/categories/delete", "alice", { categoryId: "shop", moveToCategoryId: "home" })).status).toBe(500);
    expect((await fs.get(shop))?.data.deleting).toBe(true);
    // changedAt が進まないと、端末はカテゴリを読み直さず「削除を再開」を出せない（設計書12章）
    expect(await changedAt()).toBeGreaterThan(before);
  });

  it("stops moving todos when the destination starts being deleted", async () => {
    const familyId = await createFamily();
    const cats = `families/${familyId}/categories`;
    const todo = `families/${familyId}/todos/a`;
    await fs.commit([
      fs.set(`${cats}/x`, { name: "X", order: 1, deleting: false }),
      fs.set(`${cats}/y`, { name: "Y", order: 2, deleting: false }),
      fs.set(`${cats}/z`, { name: "Z", order: 3, deleting: false }),
      fs.set(todo, { categoryId: "x", title: "t" }),
    ]);
    // X を Y へ移そうとしている最中に、ほかの人が Y を Z へ移して削除し終える
    const slow = new Firestore(PROJECT, async () => "owner", `http://${HOST}/v1`);
    const runQuery = slow.runQuery.bind(slow);
    const plain = deps;
    slow.runQuery = async (...args) => {
      const found = await runQuery(...args);
      const interrupted = deps;
      deps = plain;
      expect((await call("/categories/delete", "alice", { categoryId: "y", moveToCategoryId: "z" })).body).toEqual({ ok: true });
      deps = interrupted;
      return found;
    };
    deps = { ...deps, fs: slow };
    expect((await call("/categories/delete", "alice", { categoryId: "x", moveToCategoryId: "y" })).body).toEqual({
      error: "invalid_destination",
    });
    // TODO は消えた Y に移らず、X は削除中のまま残るので、別の移動先で再開できる
    expect((await fs.get(todo))?.data.categoryId).toBe("x");
    expect((await fs.get(`${cats}/x`))?.data.deleting).toBe(true);
    deps = plain;
    expect((await call("/categories/delete", "alice", { categoryId: "x", moveToCategoryId: "z" })).body).toEqual({ ok: true });
    expect((await fs.get(todo))?.data.categoryId).toBe("z");
  });

  // 時間の余裕は、同時に参加するテストと同じ理由
  it("lets only one of two categories be deleted into each other", { timeout: 60_000 }, async () => {
    const familyId = await createFamily();
    const cats = `families/${familyId}/categories`;
    const initial = (await fs.listIds(cats))[0]!;
    await fs.commit([
      fs.set(`${cats}/x`, { name: "X", order: 1, deleting: false }),
      fs.set(`families/${familyId}/todos/a`, { categoryId: initial, title: "a" }),
      fs.set(`families/${familyId}/todos/b`, { categoryId: "x", title: "b" }),
    ]);
    const results = await Promise.all([
      call("/categories/delete", "alice", { categoryId: "x", moveToCategoryId: initial }),
      call("/categories/delete", "alice", { categoryId: initial, moveToCategoryId: "x" }),
    ]);
    expect(results.map((r) => r.status).sort()).toEqual([200, 400]);
    // 2つのうち1つだけが残り、TODO はすべてそこにある
    const rest = (await fs.listIds(cats)).filter((id) => id === initial || id === "x");
    expect(rest).toHaveLength(1);
    const todos = await fs.runQuery(`families/${familyId}`, { from: [{ collectionId: "todos" }] });
    expect(todos.map((t) => t.data.categoryId)).toEqual([rest[0], rest[0]]);
  });

  /** TODO を n 件まとめて作る（1回の書き込みは400件まで） */
  async function createTodos(familyId: string, n: number, data: Record<string, unknown>) {
    const writes = Array.from({ length: n }, (_, i) => fs.set(`families/${familyId}/todos/many${i}`, data));
    for (let i = 0; i < n; i += 400) await fs.commit(writes.slice(i, i + 400));
  }

  it("moves every todo of a category that does not fit in one batch", async () => {
    const familyId = await createFamily();
    const cats = `families/${familyId}/categories`;
    await fs.commit([fs.set(`${cats}/shop`, { name: "買い物", order: 1 }), fs.set(`${cats}/home`, { name: "家", order: 2 })]);
    await createTodos(familyId, 401, { categoryId: "shop", title: "t" }); // 400件ずつ移すので2回に分かれる
    expect((await call("/categories/delete", "alice", { categoryId: "shop", moveToCategoryId: "home" })).body).toEqual({ ok: true });
    const todos = await fs.runQuery(`families/${familyId}`, { from: [{ collectionId: "todos" }] });
    expect(todos).toHaveLength(401);
    expect(todos.every((t) => t.data.categoryId === "home")).toBe(true);
    expect(await fs.get(`${cats}/shop`)).toBeNull();
  });

  it("purges more todos than fit in one batch", async () => {
    const familyId = await createFamily();
    const deletedAt = new Date(now.getTime() - 31 * 24 * 3600 * 1000);
    await createTodos(familyId, 401, { deleted: true, deletedAt }); // 400件ずつ消すので2回に分かれる
    expect(await purgeOldTodos(deps)).toBe(401);
    expect(await fs.runQuery(`families/${familyId}`, { from: [{ collectionId: "todos" }] })).toEqual([]);
  });

  it("lists every family across pages", async () => {
    const ids = ["f1", "f2", "f3", "f4", "f5"];
    await fs.commit(ids.map((id) => fs.set(`families/${id}`, { memberUids: [] })));
    expect((await fs.listIds("families", 2)).sort()).toEqual(ids);
  });

  it("purges only todos deleted more than 30 days ago", async () => {
    const familyId = await createFamily();
    const todos = `families/${familyId}/todos`;
    const day = 24 * 3600 * 1000;
    await fs.commit([
      fs.set(`${todos}/old`, { deleted: true, deletedAt: new Date(now.getTime() - 31 * day) }),
      fs.set(`${todos}/recent`, { deleted: true, deletedAt: new Date(now.getTime() - 29 * day) }),
      fs.set(`${todos}/alive`, { deleted: false, deletedAt: null }),
      // deletedAt が古くても、削除の印が無ければ消さない（削除の直前に deleted を確かめる、設計書12章）
      fs.set(`${todos}/unmarked`, { deleted: false, deletedAt: new Date(now.getTime() - 31 * day) }),
    ]);
    expect(await purgeOldTodos(deps)).toBe(1);
    expect(await fs.get(`${todos}/old`)).toBeNull();
    expect(await fs.get(`${todos}/recent`)).not.toBeNull();
    expect(await fs.get(`${todos}/alive`)).not.toBeNull();
    expect(await fs.get(`${todos}/unmarked`)).not.toBeNull();
  });

  it("purges todos done more than 90 days ago", async () => {
    const familyId = await createFamily();
    const todos = `families/${familyId}/todos`;
    const ago = (days: number) => new Date(now.getTime() - days * 24 * 3600 * 1000);
    await fs.commit([
      fs.set(`${todos}/old`, { done: true, doneAt: ago(91), deleted: false, deletedAt: null }),
      fs.set(`${todos}/recent`, { done: true, doneAt: ago(89), deleted: false, deletedAt: null }),
      // 作成がどれだけ古くても、未完了なら消さない
      fs.set(`${todos}/open`, { done: false, doneAt: null, createdAt: ago(400), deleted: false, deletedAt: null }),
      // doneAt が古くても、完了でなければ消さない
      fs.set(`${todos}/undone`, { done: false, doneAt: ago(91), deleted: false, deletedAt: null }),
      // 削除したものは、完了が古くても削除から30日は残す
      fs.set(`${todos}/deleted`, { done: true, doneAt: ago(91), deleted: true, deletedAt: ago(1) }),
      // 両方の条件に当たっても、1件として数える
      fs.set(`${todos}/both`, { done: true, doneAt: ago(91), deleted: true, deletedAt: ago(31) }),
    ]);
    expect(await purgeOldTodos(deps)).toBe(2);
    expect((await fs.listIds(todos)).sort()).toEqual(["deleted", "open", "recent", "undone"]);
  });
});

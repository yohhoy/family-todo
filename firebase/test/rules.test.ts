/**
 * セキュリティルール（設計書14章）のテスト。アプリが実際に行う書き込みの形で確かめる。
 * `npm test`（firebase/ で実行）がエミュレータを起動して流す。
 */
import { readFileSync } from "node:fs";
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment,
  type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import {
  Timestamp,
  collection,
  deleteDoc,
  deleteField,
  doc,
  getDoc,
  getDocs,
  serverTimestamp,
  setDoc,
  updateDoc,
  writeBatch,
  type Firestore,
} from "firebase/firestore";
import { afterAll, beforeAll, beforeEach, describe, it } from "vitest";

let env: RulesTestEnvironment;
const F = "fam1";

beforeAll(async () => {
  env = await initializeTestEnvironment({
    projectId: "demo-family-todo",
    firestore: { rules: readFileSync(new URL("../firestore.rules", import.meta.url), "utf8") },
  });
});
afterAll(() => env.cleanup());

beforeEach(async () => {
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await setDoc(doc(db, `families/${F}`), {
      memberUids: ["alice", "bob"],
      memberNames: { alice: "ママ", bob: "パパ" },
      changedAt: Timestamp.fromMillis(0),
    });
    await setDoc(doc(db, `users/alice`), { familyId: F });
    await setDoc(doc(db, `families/${F}/categories/c1`), {
      name: "未分類", order: 0, deleting: false, createdBy: "alice", createdAt: Timestamp.now(), updatedAt: Timestamp.now(),
    });
    await setDoc(doc(db, `families/${F}/categories/gone`), {
      name: "削除中", order: 1, deleting: true, createdBy: "alice", createdAt: Timestamp.now(), updatedAt: Timestamp.now(),
    });
    await setDoc(doc(db, `families/${F}/todos/t1`), newTodoData("alice", { createdAt: Timestamp.now(), updatedAt: Timestamp.now() }));
  });
});

const as = (uid: string): Firestore => env.authenticatedContext(uid).firestore();

/** アプリが新規登録で書く形 */
function newTodoData(uid: string, overrides: Record<string, unknown> = {}) {
  return {
    categoryId: "c1",
    title: "牛乳を買う",
    note: "",
    done: false,
    doneBy: null,
    doneAt: null,
    assigneeUid: null,
    dueDate: null,
    important: false,
    order: -1.5,
    deleted: false,
    deletedAt: null,
    createdBy: uid,
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp(),
    ...overrides,
  };
}

/** 変更と同じバッチで家族の changedAt を進める（設計書11章） */
async function commitWithChangedAt(db: Firestore, fn: (b: ReturnType<typeof writeBatch>) => void) {
  const b = writeBatch(db);
  fn(b);
  b.update(doc(db, `families/${F}`), { changedAt: serverTimestamp() });
  await b.commit();
}

describe("families", () => {
  it("members can read; others cannot", async () => {
    await assertSucceeds(getDoc(doc(as("alice"), `families/${F}`)));
    await assertFails(getDoc(doc(as("eve"), `families/${F}`)));
    await assertFails(getDoc(doc(env.unauthenticatedContext().firestore(), `families/${F}`)));
  });

  it("a member can change only changedAt and their own nickname", async () => {
    const db = as("alice");
    await assertSucceeds(updateDoc(doc(db, `families/${F}`), { "memberNames.alice": "おかあさん", changedAt: serverTimestamp() }));
    await assertFails(updateDoc(doc(db, `families/${F}`), { "memberNames.bob": "x", changedAt: serverTimestamp() }));
    await assertFails(updateDoc(doc(db, `families/${F}`), { "memberNames.alice": "", changedAt: serverTimestamp() }));
    await assertFails(updateDoc(doc(db, `families/${F}`), { "memberNames.alice": "あ".repeat(21), changedAt: serverTimestamp() }));
    await assertFails(updateDoc(doc(db, `families/${F}`), { memberUids: ["alice"], changedAt: serverTimestamp() }));
    await assertFails(updateDoc(doc(db, `families/${F}`), { changedAt: Timestamp.fromMillis(1) }));
    await assertFails(updateDoc(doc(as("eve"), `families/${F}`), { changedAt: serverTimestamp() }));
  });

  it("apps can neither create nor delete a family (only Workers create, 設計書12章)", async () => {
    // 家族の作成は許可したアカウントだけ。アプリから直接作れると許可制が意味を失う
    const family = { memberUids: ["eve"], memberNames: { eve: "イブ" }, changedAt: serverTimestamp() };
    await assertFails(setDoc(doc(as("eve"), "families/new"), family));
    await assertFails(deleteDoc(doc(as("alice"), `families/${F}`)));
  });

  it("outsiders cannot read the family's todos or categories", async () => {
    for (const db of [as("eve"), env.unauthenticatedContext().firestore()]) {
      await assertFails(getDoc(doc(db, `families/${F}/todos/t1`)));
      await assertFails(getDocs(collection(db, `families/${F}/todos`)));
      await assertFails(getDoc(doc(db, `families/${F}/categories/c1`)));
      await assertFails(getDocs(collection(db, `families/${F}/categories`)));
    }
    // メンバーは読める（上の拒否がルール以外の理由で起きていないことの確認）
    await assertSucceeds(getDocs(collection(as("bob"), `families/${F}/todos`)));
    await assertSucceeds(getDocs(collection(as("bob"), `families/${F}/categories`)));
  });

  it("users docs are readable only by the owner and never writable", async () => {
    await assertSucceeds(getDoc(doc(as("alice"), "users/alice")));
    await assertFails(getDoc(doc(as("bob"), "users/alice")));
    await assertFails(setDoc(doc(as("alice"), "users/alice"), { familyId: "other" }));
  });
});

describe("todos", () => {
  it("creates a todo together with changedAt", async () => {
    const db = as("alice");
    await assertSucceeds(commitWithChangedAt(db, (b) => b.set(doc(db, `families/${F}/todos/new`), newTodoData("alice"))));
  });

  it("rejects invalid new todos", async () => {
    const db = as("alice");
    const create = (o: Record<string, unknown>) => setDoc(doc(db, `families/${F}/todos/new`), newTodoData("alice", o));
    await assertFails(create({ categoryId: "gone" }));
    await assertFails(create({ categoryId: "missing" }));
    await assertFails(create({ title: "" }));
    await assertFails(create({ title: "あ".repeat(51) }));
    await assertFails(create({ note: "あ".repeat(201) }));
    await assertFails(create({ assigneeUid: "eve" }));
    await assertFails(create({ dueDate: "2026/12/18" }));
    await assertFails(create({ createdBy: "bob" }));
    await assertFails(create({ extra: 1 }));
    await assertFails(create({ deleted: true, deletedAt: serverTimestamp() }));
    await assertFails(setDoc(doc(as("eve"), `families/${F}/todos/new`), newTodoData("eve")));
    // 上限ちょうどは通る
    await assertSucceeds(create({ title: "あ".repeat(50), note: "い".repeat(200), assigneeUid: "bob", dueDate: "2026-12-31", important: true }));
  });

  it("accepts partial updates of valid values", async () => {
    const db = as("bob");
    await assertSucceeds(updateDoc(doc(db, `families/${F}/todos/t1`), { title: "豆乳を買う", updatedAt: serverTimestamp() }));
    await assertSucceeds(updateDoc(doc(db, `families/${F}/todos/t1`), { important: true, updatedAt: serverTimestamp() }));
    await assertSucceeds(updateDoc(doc(db, `families/${F}/todos/t1`), { order: 3.25, updatedAt: serverTimestamp() }));
    await assertFails(updateDoc(doc(db, `families/${F}/todos/t1`), { title: "x" })); // updatedAt なし
    await assertFails(updateDoc(doc(db, `families/${F}/todos/t1`), { categoryId: "gone", updatedAt: serverTimestamp() }));
    await assertFails(updateDoc(doc(db, `families/${F}/todos/t1`), { createdBy: "bob", updatedAt: serverTimestamp() }));
  });

  it("rejects updates with values of the wrong kind or an outsider as assignee", async () => {
    const ref = doc(as("bob"), `families/${F}/todos/t1`);
    const upd = (v: Record<string, unknown>) => updateDoc(ref, { ...v, updatedAt: serverTimestamp() });
    await assertSucceeds(upd({ assigneeUid: "alice" }));
    await assertFails(upd({ assigneeUid: "eve" })); // 家族の外の人
    await assertFails(upd({ important: "yes" }));
    await assertFails(upd({ order: "1" }));
    await assertFails(upd({ dueDate: "2026/12/24" }));
    await assertFails(upd({ title: "" }));
    await assertFails(upd({ note: "あ".repeat(201) }));
    await assertFails(upd({ unknownField: 1 }));
  });

  it("outsiders cannot update, complete or delete a todo", async () => {
    const changes = (uid: string): Record<string, unknown>[] => [
      { title: "x" },
      { done: true, doneBy: uid, doneAt: serverTimestamp() },
      { deleted: true, deletedAt: serverTimestamp() },
    ];
    for (const db of [as("eve"), env.unauthenticatedContext().firestore()]) {
      for (const c of changes("eve")) {
        await assertFails(updateDoc(doc(db, `families/${F}/todos/t1`), { ...c, updatedAt: serverTimestamp() }));
      }
    }
    // メンバーなら同じ形の変更が通る（上の拒否がほかの理由で起きていないことの確認）
    for (const c of changes("bob")) {
      await assertSucceeds(updateDoc(doc(as("bob"), `families/${F}/todos/t1`), { ...c, updatedAt: serverTimestamp() }));
    }
  });

  it("never changes who created a todo and when", async () => {
    const upd = (v: Record<string, unknown>) =>
      updateDoc(doc(as("alice"), `families/${F}/todos/t1`), { ...v, updatedAt: serverTimestamp() });
    await assertFails(upd({ createdBy: "bob" }));
    await assertFails(upd({ createdAt: serverTimestamp() }));
    await assertSucceeds(upd({ title: "x" }));
  });

  it("completes as yourself with the server time, and can undo", async () => {
    const db = as("bob");
    const ref = doc(db, `families/${F}/todos/t1`);
    await assertFails(updateDoc(ref, { done: true, doneBy: "alice", doneAt: serverTimestamp(), updatedAt: serverTimestamp() }));
    await assertFails(updateDoc(ref, { done: true, doneBy: "bob", doneAt: Timestamp.now(), updatedAt: serverTimestamp() }));
    await assertSucceeds(updateDoc(ref, { done: true, doneBy: "bob", doneAt: serverTimestamp(), updatedAt: serverTimestamp() }));
    // もう一人が同じ TODO を完了しようとすると拒否される（二重完了）
    await assertFails(
      updateDoc(doc(as("alice"), `families/${F}/todos/t1`), { done: true, doneBy: "alice", doneAt: serverTimestamp(), updatedAt: serverTimestamp() }),
    );
    // 完了済みのままでも、星などほかの項目は変えられる
    await assertSucceeds(updateDoc(doc(as("alice"), `families/${F}/todos/t1`), { important: true, updatedAt: serverTimestamp() }));
    await assertSucceeds(updateDoc(ref, { done: false, doneBy: null, doneAt: null, updatedAt: serverTimestamp() }));
  });

  it("deletes by marking with the server time; deleted todos are frozen", async () => {
    const db = as("bob");
    const ref = doc(db, `families/${F}/todos/t1`);
    await assertFails(updateDoc(ref, { deleted: true, deletedAt: Timestamp.fromMillis(0), updatedAt: serverTimestamp() }));
    await assertFails(updateDoc(ref, { deletedAt: serverTimestamp(), updatedAt: serverTimestamp() }));
    await assertSucceeds(updateDoc(ref, { deleted: true, deletedAt: serverTimestamp(), updatedAt: serverTimestamp() }));
    await assertFails(updateDoc(ref, { title: "x", updatedAt: serverTimestamp() }));
    await assertFails(updateDoc(ref, { deleted: false, deletedAt: deleteField(), updatedAt: serverTimestamp() }));
  });

  it("apps never delete a todo for real (physical deletion is Workers' job)", async () => {
    await assertFails(deleteDoc(doc(as("alice"), `families/${F}/todos/t1`)));
  });

  it("keeps an assignee who left the family when editing other fields", async () => {
    await env.withSecurityRulesDisabled((ctx) =>
      updateDoc(doc(ctx.firestore(), `families/${F}/todos/t1`), { assigneeUid: "former" }),
    );
    const ref = doc(as("alice"), `families/${F}/todos/t1`);
    await assertSucceeds(updateDoc(ref, { done: true, doneBy: "alice", doneAt: serverTimestamp(), updatedAt: serverTimestamp() }));
  });
});

describe("categories", () => {
  const cat = (uid: string, o: Record<string, unknown> = {}) => ({
    name: "🛒 買い物", order: 2, deleting: false, createdBy: uid, createdAt: serverTimestamp(), updatedAt: serverTimestamp(), ...o,
  });

  it("members create, rename and reorder; only Workers delete", async () => {
    const db = as("alice");
    await assertSucceeds(commitWithChangedAt(db, (b) => b.set(doc(db, `families/${F}/categories/c2`), cat("alice"))));
    await assertSucceeds(updateDoc(doc(as("bob"), `families/${F}/categories/c2`), { name: "買い物", updatedAt: serverTimestamp() }));
    await assertSucceeds(updateDoc(doc(as("bob"), `families/${F}/categories/c2`), { order: 0.5, updatedAt: serverTimestamp() }));
    await assertFails(updateDoc(doc(db, `families/${F}/categories/c2`), { deleting: true, updatedAt: serverTimestamp() }));
    await assertFails(updateDoc(doc(db, `families/${F}/categories/gone`), { name: "x", updatedAt: serverTimestamp() }));
    await assertFails(setDoc(doc(db, `families/${F}/categories/c3`), cat("alice", { name: "あ".repeat(31) })));
    await assertFails(setDoc(doc(db, `families/${F}/categories/c3`), cat("bob")));
    await assertFails(setDoc(doc(as("eve"), `families/${F}/categories/c3`), cat("eve")));
    await assertFails(deleteDoc(doc(db, `families/${F}/categories/c2`)));
  });

  it("outsiders cannot rename or reorder a category", async () => {
    const changes = [{ name: "x" }, { order: 5 }];
    for (const db of [as("eve"), env.unauthenticatedContext().firestore()]) {
      for (const c of changes) {
        await assertFails(updateDoc(doc(db, `families/${F}/categories/c1`), { ...c, updatedAt: serverTimestamp() }));
      }
    }
    for (const c of changes) {
      await assertSucceeds(updateDoc(doc(as("bob"), `families/${F}/categories/c1`), { ...c, updatedAt: serverTimestamp() }));
    }
  });

  it("rejects invalid categories, both new and updated", async () => {
    const db = as("alice");
    const invalid: Record<string, unknown>[] = [
      { name: "" }, { name: "あ".repeat(31) }, { name: 1 }, { order: "1" }, { extra: 1 }, { updatedAt: Timestamp.fromMillis(0) },
    ];
    for (const v of invalid) {
      await assertFails(setDoc(doc(db, `families/${F}/categories/c3`), cat("alice", v)));
      await assertFails(updateDoc(doc(db, `families/${F}/categories/c1`), { updatedAt: serverTimestamp(), ...v }));
    }
    await assertFails(setDoc(doc(db, `families/${F}/categories/c3`), cat("alice", { createdAt: Timestamp.fromMillis(0) })));
    await assertFails(setDoc(doc(db, `families/${F}/categories/c3`), cat("alice", { deleting: true })));
    // 上限ちょうどは通る
    await assertSucceeds(setDoc(doc(db, `families/${F}/categories/c3`), cat("alice", { name: "あ".repeat(30) })));
  });

  it("never changes who created a category and when", async () => {
    const upd = (v: Record<string, unknown>) =>
      updateDoc(doc(as("alice"), `families/${F}/categories/c1`), { ...v, updatedAt: serverTimestamp() });
    await assertFails(upd({ createdBy: "bob" }));
    await assertFails(upd({ createdAt: serverTimestamp() }));
    await assertSucceeds(upd({ name: "x" }));
  });
});

describe("invites", () => {
  it("are never readable or writable by apps", async () => {
    await assertFails(getDoc(doc(as("alice"), "invites/ABCDEFGHJK")));
    await assertFails(setDoc(doc(as("alice"), "invites/ABCDEFGHJK"), { familyId: F }));
  });
});

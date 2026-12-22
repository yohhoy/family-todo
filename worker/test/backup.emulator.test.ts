/** バックアップの書き出しと読み込み。`npm run test:emulator` で実行する */
import { beforeEach, describe, expect, it } from "vitest";
import { BackupFormatError, exportFamily, importFamily, type Backup } from "../src/backup.ts";
import { Firestore } from "../src/firestore.ts";

const HOST = (globalThis as { process?: { env: Record<string, string | undefined> } }).process?.env.FIRESTORE_EMULATOR_HOST;
// app.emulator.test.ts と並行して動き、どちらもテストのたびに中身を全部消すので、プロジェクトを分ける
const PROJECT = "demo-family-todo-backup";
const NOW = new Date("2026-12-20T00:00:00Z");

describe.skipIf(!HOST)("backup on the Firestore emulator", () => {
  const fs = new Firestore(PROJECT, async () => "owner", `http://${HOST}/v1`);
  const clear = () => fetch(`http://${HOST}/emulator/v1/projects/${PROJECT}/databases/(default)/documents`, { method: "DELETE" });

  beforeEach(async () => {
    await clear();
    await fs.commit([
      fs.set("families/f1", { memberUids: ["alice"], memberNames: { alice: "ママ" }, changedAt: new Date("2026-01-01T00:00:00Z") }),
      fs.set("families/f1/categories/c1", { name: "買物", order: 1, deleting: false, createdBy: "alice", createdAt: new Date("2026-01-01T00:00:00Z"), updatedAt: new Date("2026-01-01T00:00:00Z") }),
      fs.set("families/f1/todos/t1", {
        categoryId: "c1", title: "牛乳", note: "2本", done: true, doneAt: new Date("2026-02-01T00:00:00Z"),
        assigneeUid: "alice", dueDate: "2026-02-02", important: true, order: 1, deleted: false, deletedAt: null,
        createdBy: "alice", createdAt: new Date("2026-01-02T00:00:00Z"), updatedAt: new Date("2026-02-01T00:00:00Z"),
      }),
    ]);
  });

  it("書き出したものを空の家族に読み込むと、同じ内容に戻る", async () => {
    const backup = await exportFamily(fs, "f1", NOW);
    expect(backup.todos[0]).toMatchObject({ id: "t1", title: "牛乳", doneAt: "2026-02-01T00:00:00.000Z" });
    await clear();
    await fs.commit([fs.set("families/f1", { memberUids: ["alice"], memberNames: {}, changedAt: new Date(0) })]);
    const r = await importFamily(fs, "f1", JSON.parse(JSON.stringify(backup)), { now: NOW });
    expect(r.todos.written).toBe(1);
    const again = await exportFamily(fs, "f1", NOW);
    expect(again.todos).toEqual(backup.todos);
    expect(again.categories).toEqual(backup.categories);
    const family = await fs.get("families/f1");
    expect((family!.data.changedAt as Date).getTime()).toBeGreaterThan(0);
  });

  it("既にある ID は飛ばし、overwrite で上書きする", async () => {
    const backup = await exportFamily(fs, "f1", NOW);
    backup.todos[0]!.title = "牛乳（変更）";
    const skipped = await importFamily(fs, "f1", backup, { now: NOW });
    expect(skipped.todos).toEqual({ written: 0, skipped: 1 });
    expect((await fs.get("families/f1/todos/t1"))!.data.title).toBe("牛乳");
    await importFamily(fs, "f1", backup, { now: NOW, overwrite: true });
    expect((await fs.get("families/f1/todos/t1"))!.data.title).toBe("牛乳（変更）");
  });

  it("id の無い TODO には新しい ID を振り、家族にいない割当者は外す。dryRun は書かない", async () => {
    const data = {
      format: "family-todo-backup", version: 1,
      categories: [],
      todos: [{ categoryId: "c1", title: "移行したTODO", assigneeUid: "stranger" }],
    };
    const dry = await importFamily(fs, "f1", data, { now: NOW, dryRun: true, newId: () => "n1" });
    expect(dry.todos.written).toBe(1);
    expect(await fs.get("families/f1/todos/n1")).toBeNull();
    const r = await importFamily(fs, "f1", data, { now: NOW, newId: () => "n1" });
    expect(r.assigneesCleared).toBe(1);
    expect((await fs.get("families/f1/todos/n1"))!.data).toMatchObject({ title: "移行したTODO", assigneeUid: null, createdBy: "alice", done: false });
  });

  it("内容に問題があれば、何も書かずに全部の問題を返す", async () => {
    const data: Backup = {
      format: "family-todo-backup", version: 1, exportedAt: "", familyId: "f1", memberNames: {},
      categories: [],
      todos: [{ categoryId: "nope", title: "" }, { id: "x", categoryId: "c1", title: "ok", dueDate: "明日" }],
    };
    const err = await importFamily(fs, "f1", data, { now: NOW }).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(BackupFormatError);
    expect((err as BackupFormatError).problems.length).toBe(3);
    expect(await fs.get("families/f1/todos/x")).toBeNull();
  });
});

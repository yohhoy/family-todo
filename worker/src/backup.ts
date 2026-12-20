/**
 * バックアップの書き出し（export）と読み込み（import）。設計書には載せていない運用ツールで、
 * 管理者が PC から `tools/backup.ts` 経由で使う（docs/development.md）。
 * 読み込みは管理者権限で書くので、セキュリティルールは通らない。ルールと同じ入力チェックをここで行う。
 */
import { type Firestore, SERVER_TIME, type Write } from "./firestore.ts";

export const BACKUP_FORMAT = "family-todo-backup";
export const BACKUP_VERSION = 1;

/** JSON に書く日時の項目。ファイルでは ISO 8601 の文字列 */
const TIME_FIELDS = ["createdAt", "doneAt", "deletedAt"] as const;

export interface BackupCategory {
  id: string;
  name: string;
  order: number;
  createdBy?: string;
  createdAt?: string | null;
}

export interface BackupTodo {
  /** 省略すると、読み込み時に新しい ID を振る（ほかのアプリからの移行用） */
  id?: string;
  categoryId: string;
  title: string;
  note?: string;
  done?: boolean;
  doneAt?: string | null;
  assigneeUid?: string | null;
  dueDate?: string | null;
  important?: boolean;
  /** 省略すると、ファイルの順に並べる */
  order?: number;
  deleted?: boolean;
  deletedAt?: string | null;
  createdBy?: string;
  createdAt?: string | null;
}

export interface Backup {
  format: typeof BACKUP_FORMAT;
  version: typeof BACKUP_VERSION;
  exportedAt: string;
  familyId: string;
  /** 参考情報。読み込みでは使わない */
  memberNames: Record<string, string>;
  categories: BackupCategory[];
  todos: BackupTodo[];
}

function iso(v: unknown): string | null {
  return v instanceof Date ? v.toISOString() : null;
}

function pick(data: Record<string, unknown>, keys: string[]): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const k of keys) if (k in data) out[k] = data[k] instanceof Date ? iso(data[k]) : data[k];
  return out;
}

export async function exportFamily(fs: Firestore, familyId: string, now: Date): Promise<Backup> {
  const family = await fs.get(`families/${familyId}`);
  if (!family) throw new Error(`家族 ${familyId} が見つかりません`);
  const parent = `families/${familyId}`;
  const categories = await fs.runQuery(parent, { from: [{ collectionId: "categories" }] });
  const todos = await fs.runQuery(parent, { from: [{ collectionId: "todos" }] });
  const names = family.data.memberNames;
  return {
    format: BACKUP_FORMAT,
    version: BACKUP_VERSION,
    exportedAt: now.toISOString(),
    familyId,
    memberNames: typeof names === "object" && names ? (names as Record<string, string>) : {},
    categories: categories
      .map((d) => ({ id: d.id, ...pick(d.data, ["name", "order", "createdBy", "createdAt"]) }) as unknown as BackupCategory)
      .sort((a, b) => a.order - b.order || a.id.localeCompare(b.id)),
    todos: todos
      .map(
        (d) =>
          ({
            id: d.id,
            ...pick(d.data, [
              "categoryId", "title", "note", "done", "doneAt", "assigneeUid", "dueDate",
              "important", "order", "deleted", "deletedAt", "createdBy", "createdAt",
            ]),
          }) as unknown as BackupTodo,
      )
      .sort((a, b) => (a.order ?? 0) - (b.order ?? 0) || (a.id ?? "").localeCompare(b.id ?? "")),
  };
}

export interface ImportOptions {
  /** 同じ ID が既にあるとき、上書きする。しなければ飛ばす */
  overwrite?: boolean;
  /** 書き込まず、結果の件数だけ返す */
  dryRun?: boolean;
  now: Date;
  /** 新しい ID の元（テストで差し替える） */
  newId?: () => string;
}

export interface ImportResult {
  categories: { written: number; skipped: number };
  todos: { written: number; skipped: number };
  /** 割当者が家族のメンバーでないため、未設定にした件数 */
  assigneesCleared: number;
}

export class BackupFormatError extends Error {
  constructor(readonly problems: string[]) {
    super(`バックアップの内容に問題があります:\n${problems.map((p) => `  - ${p}`).join("\n")}`);
    this.name = "BackupFormatError";
  }
}

const ID_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
function randomId(): string {
  const buf = new Uint8Array(20);
  crypto.getRandomValues(buf);
  return Array.from(buf, (b) => ID_CHARS[b % ID_CHARS.length]).join("");
}

function parseTime(v: unknown, label: string, problems: string[]): Date | null {
  if (v === undefined || v === null) return null;
  const d = typeof v === "string" ? new Date(v) : null;
  if (!d || Number.isNaN(d.getTime())) {
    problems.push(`${label}: 日時が正しくありません`);
    return null;
  }
  return d;
}

function isId(v: unknown): v is string {
  return typeof v === "string" && /^[A-Za-z0-9_-]{1,64}$/.test(v);
}

const BATCH = 400;

export async function importFamily(
  fs: Firestore,
  familyId: string,
  input: unknown,
  opts: ImportOptions,
): Promise<ImportResult> {
  const problems: string[] = [];
  const b = input as Partial<Backup> | null;
  if (!b || b.format !== BACKUP_FORMAT || b.version !== BACKUP_VERSION) {
    throw new BackupFormatError([`format が ${BACKUP_FORMAT}、version が ${BACKUP_VERSION} のファイルではありません`]);
  }
  if (!Array.isArray(b.categories) || !Array.isArray(b.todos)) {
    throw new BackupFormatError(["categories と todos は配列で指定します"]);
  }
  const family = await fs.get(`families/${familyId}`);
  if (!family) throw new Error(`家族 ${familyId} が見つかりません`);
  const members = Array.isArray(family.data.memberUids) ? (family.data.memberUids as string[]) : [];
  const newId = opts.newId ?? randomId;
  const base = `families/${familyId}`;

  const existingCats = new Set(await fs.listIds(`${base}/categories`));
  const existingTodos = new Set(await fs.listIds(`${base}/todos`));

  type Item = { path: string; data: Record<string, unknown>; exists: boolean };
  const cats: Item[] = [];
  const catIds = new Set(existingCats);
  const seen = new Set<string>();
  b.categories.forEach((c, i) => {
    const label = `categories[${i}]`;
    if (!isId(c.id)) return void problems.push(`${label}: id が必要です（英数字、_、-）`);
    if (seen.has(`c/${c.id}`)) return void problems.push(`${label}: id が重複しています`);
    seen.add(`c/${c.id}`);
    if (typeof c.name !== "string" || c.name.length < 1 || c.name.length > 30) problems.push(`${label}: name は1〜30文字です`);
    if (typeof c.order !== "number") problems.push(`${label}: order は数値です`);
    const createdAt = parseTime(c.createdAt, `${label}.createdAt`, problems);
    catIds.add(c.id);
    cats.push({
      path: `${base}/categories/${c.id}`,
      exists: existingCats.has(c.id),
      data: {
        name: c.name, order: c.order, deleting: false,
        createdBy: c.createdBy ?? members[0] ?? "",
        createdAt: createdAt ?? opts.now, updatedAt: SERVER_TIME,
      },
    });
  });

  const todos: Item[] = [];
  let assigneesCleared = 0;
  b.todos.forEach((t, i) => {
    const label = `todos[${i}]`;
    let id = t.id;
    if (id === undefined) id = newId();
    else if (!isId(id)) return void problems.push(`${label}: id が正しくありません`);
    if (seen.has(`t/${id}`)) return void problems.push(`${label}: id が重複しています`);
    seen.add(`t/${id}`);
    if (typeof t.title !== "string" || t.title.length < 1 || t.title.length > 50) problems.push(`${label}: title は1〜50文字です`);
    if (t.note !== undefined && (typeof t.note !== "string" || t.note.length > 200)) problems.push(`${label}: note は200文字までです`);
    if (typeof t.categoryId !== "string" || !catIds.has(t.categoryId)) problems.push(`${label}: categoryId のカテゴリがありません`);
    if (t.dueDate != null && (typeof t.dueDate !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(t.dueDate))) problems.push(`${label}: dueDate は YYYY-MM-DD です`);
    if (t.order !== undefined && typeof t.order !== "number") problems.push(`${label}: order は数値です`);
    const done = t.done === true;
    const deleted = t.deleted === true;
    const [createdAt, doneAt, deletedAt] = [t.createdAt, t.doneAt, t.deletedAt].map((v, k) =>
      parseTime(v, `${label}.${TIME_FIELDS[k]}`, problems),
    ) as [Date | null, Date | null, Date | null];
    let assignee = t.assigneeUid ?? null;
    if (assignee !== null && !members.includes(assignee)) {
      assignee = null;
      assigneesCleared++;
    }
    todos.push({
      path: `${base}/todos/${id}`,
      exists: existingTodos.has(id),
      data: {
        categoryId: t.categoryId, title: t.title, note: t.note ?? "",
        done, doneAt: done ? (doneAt ?? opts.now) : null,
        assigneeUid: assignee, dueDate: t.dueDate ?? null, important: t.important === true,
        order: t.order ?? i,
        deleted, deletedAt: deleted ? (deletedAt ?? opts.now) : null,
        createdBy: t.createdBy ?? members[0] ?? "",
        createdAt: createdAt ?? opts.now, updatedAt: SERVER_TIME,
      },
    });
  });
  if (problems.length) throw new BackupFormatError(problems);

  const result: ImportResult = {
    categories: { written: 0, skipped: 0 },
    todos: { written: 0, skipped: 0 },
    assigneesCleared,
  };
  const writes: Write[] = [];
  for (const [kind, items] of [["categories", cats], ["todos", todos]] as const) {
    for (const it of items) {
      if (it.exists && !opts.overwrite) {
        result[kind].skipped++;
        continue;
      }
      result[kind].written++;
      writes.push(fs.set(it.path, it.data));
    }
  }
  if (opts.dryRun || writes.length === 0) return result;
  for (let i = 0; i < writes.length; i += BATCH) await fs.commit(writes.slice(i, i + BATCH));
  // 端末が差分取得で気づくよう、家族の changedAt も更新する
  await fs.commit([fs.update(base, [[["changedAt"], SERVER_TIME]])]);
  return result;
}

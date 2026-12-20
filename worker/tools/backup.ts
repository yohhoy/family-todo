/**
 * バックアップの書き出しと読み込み（管理者が PC で使う。docs/development.md「バックアップ」）。
 *
 *   npm run backup -- export <familyId> [出力ファイル]
 *   npm run backup -- import <familyId> <ファイル> [--overwrite] [--dry-run]
 *
 * 接続先:
 *   - FIRESTORE_EMULATOR_HOST があればエミュレータ（プロジェクトは demo- で始まるものだけ）
 *   - なければ本番。FIREBASE_PROJECT_ID と ACCESS_TOKEN（管理者の `gcloud auth print-access-token`）が要る。
 *     サービスアカウントの鍵はPCに置かない（設計書12章）。
 */
import { readFileSync, writeFileSync } from "node:fs";
import { exportFamily, importFamily, BackupFormatError } from "../src/backup.ts";
import { Firestore } from "../src/firestore.ts";

function connect(): Firestore {
  const env = process.env;
  const project = env.FIREBASE_PROJECT_ID;
  if (!project) throw new Error("FIREBASE_PROJECT_ID を設定してください");
  if (env.FIRESTORE_EMULATOR_HOST) {
    if (!project.startsWith("demo-")) throw new Error("エミュレータに使えるのは demo- で始まるプロジェクトだけです");
    return new Firestore(project, async () => "owner", `http://${env.FIRESTORE_EMULATOR_HOST}/v1`);
  }
  const token = env.ACCESS_TOKEN;
  if (!token) throw new Error("ACCESS_TOKEN を設定してください（gcloud auth print-access-token）");
  return new Firestore(project, async () => token);
}

async function main(args: string[]): Promise<void> {
  const flags = new Set(args.filter((a) => a.startsWith("--")));
  const [cmd, familyId, file] = args.filter((a) => !a.startsWith("--"));
  if ((cmd !== "export" && cmd !== "import") || !familyId || (cmd === "import" && !file)) {
    console.error("使い方: backup export <familyId> [出力ファイル] | backup import <familyId> <ファイル> [--overwrite] [--dry-run]");
    process.exit(2);
  }
  const fs = connect();
  if (cmd === "export") {
    const backup = await exportFamily(fs, familyId, new Date());
    const out = file ?? `family-todo-backup-${backup.exportedAt.slice(0, 10)}.json`;
    writeFileSync(out, JSON.stringify(backup, null, 2) + "\n", { mode: 0o600 });
    console.log(`${out} に書き出しました（カテゴリ ${backup.categories.length}、TODO ${backup.todos.length}）`);
    return;
  }
  const data: unknown = JSON.parse(readFileSync(file!, "utf8"));
  const r = await importFamily(fs, familyId, data, { overwrite: flags.has("--overwrite"), dryRun: flags.has("--dry-run"), now: new Date() });
  console.log(`${flags.has("--dry-run") ? "（書き込みなし）" : ""}カテゴリ: 書き込み ${r.categories.written}、飛ばした ${r.categories.skipped}`);
  console.log(`TODO: 書き込み ${r.todos.written}、飛ばした ${r.todos.skipped}`);
  if (r.assigneesCleared) console.log(`家族にいない割当者を未設定にした: ${r.assigneesCleared} 件`);
}

main(process.argv.slice(2)).catch((e: unknown) => {
  console.error(e instanceof BackupFormatError ? e.message : `失敗: ${e instanceof Error ? e.message : String(e)}`);
  process.exit(1);
});

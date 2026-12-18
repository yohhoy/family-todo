import { describe, expect, it } from "vitest";
import { ArrayUnion, Firestore, SERVER_TIME, decodeFields, encodeFields, fieldPath } from "../src/firestore";
import { normalizeInviteCode, newInviteCode, parseAllowedEmails } from "../src/app";
import { parseNickname } from "../src/http";

describe("encoding", () => {
  it("round-trips values", () => {
    const d = new Date("2026-12-18T00:00:00.000Z");
    const v = { s: "x", i: 3, f: 1.5, b: true, n: null, d, a: [1, "y"], m: { k: "v" } };
    expect(decodeFields(encodeFields(v))).toEqual(v);
  });

  it("quotes field path segments that are not plain identifiers", () => {
    expect(fieldPath("memberNames", "abcDEF_1")).toBe("memberNames.abcDEF_1");
    expect(fieldPath("memberNames", "1abc")).toBe("memberNames.`1abc`");
    expect(fieldPath("a", "x`y")).toBe("a.`x\\`y`");
  });

  it("builds an update with a nested map, server time and array union", () => {
    const fs = new Firestore("p", async () => "t");
    const w = fs.update("families/f", [
      [["memberUids"], new ArrayUnion(["u"])],
      [["memberNames", "9uid"], "名前"],
      [["changedAt"], SERVER_TIME],
    ]);
    expect(w).toEqual({
      update: {
        name: "projects/p/databases/(default)/documents/families/f",
        fields: { memberNames: { mapValue: { fields: { "9uid": { stringValue: "名前" } } } } },
      },
      updateMask: { fieldPaths: ["memberNames.`9uid`"] },
      updateTransforms: [
        { fieldPath: "memberUids", appendMissingElements: { values: [{ stringValue: "u" }] } },
        { fieldPath: "changedAt", setToServerValue: "REQUEST_TIME" },
      ],
      currentDocument: { exists: true },
    });
  });
});

/** 2人が同時に書いたときなど、競合した（ABORTED）トランザクションのやり直し（設計書12章） */
describe("runTransaction", () => {
  /** commit の結果を順に返す Firestore の代わり。呼ばれた操作とトランザクションを記録する */
  function fake(commits: (string | null)[]) {
    const calls: string[] = [];
    const waits: number[] = [];
    let begun = 0;
    const fetcher = (async (url: string, init: RequestInit) => {
      const method = url.slice(url.lastIndexOf(":") + 1);
      if (method === "beginTransaction") {
        calls.push(method);
        return Response.json({ transaction: `tx${++begun}` });
      }
      const { transaction } = JSON.parse(init.body as string) as { transaction: string };
      calls.push(`${method} ${transaction}`);
      const status = method === "commit" ? commits.shift() : null;
      return status ? Response.json({ error: { status } }, { status: 409 }) : Response.json({});
    }) as unknown as typeof fetch;
    const sleep = async (ms: number) => {
      waits.push(ms);
    };
    return { calls, waits, fs: new Firestore("p", async () => "t", "http://firestore.test/v1", fetcher, sleep) };
  }

  it("starts over from the reads when it was aborted", async () => {
    const { calls, fs } = fake(["ABORTED", null]);
    const seen: string[] = [];
    const result = await fs.runTransaction(async (tx) => {
      seen.push(tx);
      return { writes: [], result: `read in ${tx}` };
    });
    expect(result).toBe("read in tx2");
    expect(seen).toEqual(["tx1", "tx2"]);
    expect(calls).toEqual(["beginTransaction", "commit tx1", "rollback tx1", "beginTransaction", "commit tx2"]);
  });

  it("gives up after five attempts", async () => {
    const { calls, fs } = fake(Array<string>(10).fill("ABORTED"));
    await expect(fs.runTransaction(async () => ({ writes: [], result: null }))).rejects.toThrow("ABORTED");
    expect(calls.filter((c) => c.startsWith("commit"))).toHaveLength(5);
  });

  it("waits a different time before each retry, so that two callers do not collide again", async () => {
    const run = async () => {
      const { waits, fs } = fake(Array<string>(10).fill("ABORTED"));
      await fs.runTransaction(async () => ({ writes: [], result: null })).catch(() => undefined);
      return waits;
    };
    const [a, b] = [await run(), await run()];
    expect(a).toHaveLength(4); // 最後の失敗のあとは待たない
    a.forEach((ms, i) => expect(ms).toBeLessThan(200 * 2 ** i));
    expect(a).not.toEqual(b);
  });

  it("does not retry other failures, and rolls back", async () => {
    const denied = fake(["PERMISSION_DENIED"]);
    await expect(denied.fs.runTransaction(async () => ({ writes: [], result: null }))).rejects.toThrow("PERMISSION_DENIED");
    expect(denied.calls).toEqual(["beginTransaction", "commit tx1", "rollback tx1"]);

    const refused = fake([]);
    await expect(
      refused.fs.runTransaction(async () => {
        throw new Error("code_used");
      }),
    ).rejects.toThrow("code_used");
    expect(refused.calls).toEqual(["beginTransaction", "rollback tx1"]);
  });
});

describe("input rules", () => {
  it("invite codes are 10 characters from the alphabet and normalize", () => {
    const c = newInviteCode();
    expect(c).toMatch(/^[A-HJ-NP-Z2-9]{10}$/);
    expect(normalizeInviteCode(` ${c.slice(0, 5).toLowerCase()}-${c.slice(5)} `)).toBe(c);
    expect(() => normalizeInviteCode("ABCDE")).toThrow();
    expect(() => normalizeInviteCode("ABCDEFGHI0")).toThrow(); // 0 は使わない
  });

  it("nicknames are 1-20 characters after trimming, counted by code point", () => {
    expect(parseNickname(" ママ ")).toBe("ママ");
    expect(parseNickname("😀".repeat(20))).toBe("😀".repeat(20));
    expect(() => parseNickname("😀".repeat(21))).toThrow();
    expect(() => parseNickname("  ")).toThrow();
    expect(() => parseNickname(3)).toThrow();
  });

  it("allowed emails are lower-cased", () => {
    expect([...parseAllowedEmails(" A@x.com, b@y.com ,,")]).toEqual(["a@x.com", "b@y.com"]);
  });
});

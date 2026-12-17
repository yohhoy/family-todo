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

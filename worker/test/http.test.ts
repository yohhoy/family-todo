import { describe, expect, it } from "vitest";
import { HttpError, parseDocId, parseInstallationId, readJsonObject } from "../src/http";

const post = (body: string) => new Request("https://worker.test/x", { method: "POST", body });

/** リクエスト本文と ID の入力チェック（設計書12章） */
describe("readJsonObject", () => {
  it("reads an object and treats an empty body as {}", async () => {
    expect(await readJsonObject(post('{"a":1}'))).toEqual({ a: 1 });
    expect(await readJsonObject(post("  "))).toEqual({});
  });

  it.each([
    ["not JSON", "{", 400, "invalid_json"],
    ["an array", "[1]", 400, "invalid_json"],
    ["null", "null", 400, "invalid_json"],
    ["over 16KB", JSON.stringify({ a: "x".repeat(16 * 1024) }), 413, "body_too_large"],
  ])("rejects %s", async (_, body, status, code) => {
    await expect(readJsonObject(post(body))).rejects.toEqual(new HttpError(status, code));
  });
});

describe("ids", () => {
  it("accepts document ids of 1-128 letters, digits, _ and -", () => {
    expect(parseDocId("Ab_9-z", "bad")).toBe("Ab_9-z");
    expect(parseDocId("a".repeat(128), "bad")).toHaveLength(128);
    for (const v of ["", "a".repeat(129), "a/b", "../x", 3, null]) {
      expect(() => parseDocId(v, "bad")).toThrow(new HttpError(400, "bad"));
    }
  });

  it("installation ids are optional but must look like one", () => {
    expect(parseInstallationId(undefined)).toBeNull();
    expect(parseInstallationId(null)).toBeNull();
    expect(parseInstallationId("fid-123_x")).toBe("fid-123_x");
    for (const v of ["bad id!", "", "a".repeat(201), 5]) {
      expect(() => parseInstallationId(v)).toThrow(new HttpError(400, "invalid_installation_id"));
    }
  });
});

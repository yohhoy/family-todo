import { describe, expect, it } from "vitest";
import { sendFamilyUpdate } from "../src/fcm";

/** FCM へ送る本文（設計書11章）。TODO の中身は含めず「更新あり」と送信元だけを送る */
describe("sendFamilyUpdate", () => {
  function capture(status = 200) {
    const sent: { url: string; init: RequestInit }[] = [];
    const fetcher = (async (url: string, init: RequestInit) => {
      sent.push({ url, init });
      return new Response("{}", { status });
    }) as unknown as typeof fetch;
    return { sent, fetcher };
  }

  it("sends a high-priority data message to the family topic with the sender", async () => {
    const { sent, fetcher } = capture();
    await sendFamilyUpdate("proj", "access-token", "fam1", "fid-123", fetcher);
    expect(sent).toHaveLength(1);
    expect(sent[0]!.url).toBe("https://fcm.googleapis.com/v1/projects/proj/messages:send");
    expect((sent[0]!.init.headers as Record<string, string>).authorization).toBe("Bearer access-token");
    expect(JSON.parse(sent[0]!.init.body as string)).toEqual({
      message: { topic: "family_fam1", data: { type: "changed", sender: "fid-123" }, android: { priority: "HIGH" } },
    });
  });

  it("omits the sender when unknown (e.g. a member joined)", async () => {
    const { sent, fetcher } = capture();
    await sendFamilyUpdate("proj", "t", "fam1", null, fetcher);
    expect((JSON.parse(sent[0]!.init.body as string) as { message: { data: unknown } }).message.data).toEqual({ type: "changed" });
  });

  it("throws when FCM refuses", async () => {
    const { fetcher } = capture(403);
    await expect(sendFamilyUpdate("proj", "t", "fam1", null, fetcher)).rejects.toThrow("403");
  });
});

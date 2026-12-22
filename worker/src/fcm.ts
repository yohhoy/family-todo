import { ReasonError } from "./errors";

/**
 * FCM HTTP v1 API で家族のトピック family_{familyId} にデータメッセージを送る（設計書11章）。
 * 本文に TODO の中身は含めず「更新あり」だけを送る。
 */
export async function sendFamilyUpdate(
  projectId: string,
  accessToken: string,
  familyId: string,
  sender: string | null,
  fetcher: typeof fetch = fetch,
): Promise<void> {
  const res = await fetcher(`https://fcm.googleapis.com/v1/projects/${projectId}/messages:send`, {
    method: "POST",
    headers: { authorization: `Bearer ${accessToken}`, "content-type": "application/json" },
    body: JSON.stringify({
      message: {
        topic: `family_${familyId}`,
        // 受けた端末は sender が自分のインストール ID なら何もしない（トピック送信では送信元を除けないため）
        data: { type: "changed", ...(sender ? { sender } : {}) },
        // 省電力中の端末にも届きやすいよう高優先度で送る
        android: { priority: "HIGH" },
      },
    }),
  });
  if (!res.ok) throw new ReasonError(`fcm send failed: ${res.status}`);
}

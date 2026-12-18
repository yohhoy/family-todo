/** テスト用の鍵。実在のサービスアカウントとは関係なく、その場で作る */
export const RS256 = { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" } as const;

export async function makeKey(): Promise<CryptoKeyPair> {
  return (await crypto.subtle.generateKey(
    { ...RS256, modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]) },
    true,
    ["sign", "verify"],
  )) as CryptoKeyPair;
}

/** サービスアカウントの鍵 JSON（Google Cloud から落とすものと同じ形）と、署名を確かめる公開鍵 */
export async function makeServiceAccount(): Promise<{ json: string; publicKey: CryptoKey }> {
  const pair = await makeKey();
  const der = new Uint8Array((await crypto.subtle.exportKey("pkcs8", pair.privateKey)) as ArrayBuffer);
  const lines = btoa(String.fromCharCode(...der)).match(/.{1,64}/g)!;
  const pem = ["-----BEGIN PRIVATE KEY-----", ...lines, "-----END PRIVATE KEY-----", ""].join("\n");
  return {
    json: JSON.stringify({ client_email: "worker@example.iam.gserviceaccount.com", private_key: pem }),
    publicKey: pair.publicKey,
  };
}

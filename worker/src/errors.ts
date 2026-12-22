import { FirestoreError } from "./firestore";

/**
 * message をそのままログに出してよいエラー。
 * message は固定の文面で作り、入れてよい値は HTTP のステータスと、決めた一覧にあるエラーコードだけ。鍵、トークン、応答の本文、ほかの例外の message は入れない。
 */
export class ReasonError extends Error {
  constructor(reason: string) {
    super(reason);
    this.name = "ReasonError";
  }
}

/**
 * ログに出してよい形にする。理由まで出すのは、文面をこちらで決めている ReasonError と FirestoreError だけ。
 * ほかの例外の message には、応答や鍵の断片が入ることがある（JSON.parse など）ので、種類だけにする。
 */
export function describeForLog(e: unknown): string {
  if (e instanceof ReasonError) return e.message;
  if (e instanceof FirestoreError) return `firestore ${e.httpStatus} ${e.status}`;
  return e instanceof Error ? e.name : typeof e;
}

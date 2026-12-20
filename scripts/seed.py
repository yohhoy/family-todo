#!/usr/bin/env python3
"""動作確認用のダミーデータを、ローカルの Firebase エミュレータに入れる（docs/development.md）。

  scripts/seed.sh           最初の家族に、メンバー「パパ」とTODOを入れる。何度流しても件数は増えない
  scripts/seed.sh --reset   Firestore と Auth を空にする（家族は作り直し）

先にアプリで家族を作っておく。接続先は 127.0.0.1:8080 の demo- プロジェクトだけ。
"""
import datetime as dt
import json
import sys
import urllib.request

PROJECT = "demo-family-todo"
HOST = "http://127.0.0.1:8080"
AUTH = "http://127.0.0.1:9099"
DOCS = f"{HOST}/v1/projects/{PROJECT}/databases/(default)/documents"
HEAD = {"Authorization": "Bearer owner", "Content-Type": "application/json"}
PAPA_UID = "dummy-papa-uid"


def call(method, url, body=None):
    req = urllib.request.Request(url, data=None if body is None else json.dumps(body).encode(), method=method, headers=HEAD)
    with urllib.request.urlopen(req) as r:
        return json.loads(r.read() or b"{}")


def S(v): return {"stringValue": v}
NULL = {"nullValue": None}
now = dt.datetime.now(dt.timezone.utc)
today = dt.date.today()


def ts(days=0): return {"timestampValue": (now - dt.timedelta(days=days)).strftime("%Y-%m-%dT%H:%M:%S.000Z")}
def day(n): return (today + dt.timedelta(days=n)).isoformat()


def reset():
    call("DELETE", f"{HOST}/emulator/v1/projects/{PROJECT}/databases/(default)/documents")
    call("DELETE", f"{AUTH}/emulator/v1/projects/{PROJECT}/accounts")
    print("Firestore と Auth を空にした。アプリで家族を作り直してください")


def last(doc): return doc["name"].rsplit("/", 1)[1]


# (id, カテゴリ, タイトル, 期限の今日からの日数, 担当 m=自分 p=パパ, 重要, 完了の何日前か)
M, P = "m", "p"
ITEMS = [
    ("t01", "買物", "牛乳と卵を買う", -3, None, False, None),
    ("t02", "家事", "風呂の排水口を掃除する", -1, M, True, None),
    ("t03", "買物", "クリスマスケーキを受け取りに行く", 0, P, True, None),
    ("t04", "その他", "年賀状を投函する", 1, M, False, None),
    ("t05", "家事", "大掃除（窓・換気扇・レンジフード・玄関）", 5, P, False, None),
    ("t06", "買物", "お歳暮のお返しを選ぶ", 10, None, False, None),
    ("t07", "その他", "お年玉のポチ袋を用意する", 12, M, False, None),
    ("t08", "その他", "新年の挨拶まわりの予定を決める", 15, None, True, None),
    ("t09", "家事", "電球を交換する", None, P, False, None),
    ("t10", "買物", "洗剤の詰め替え", None, None, False, None),
    ("t11", "買物", "お正月用の餅と食材を買う", 8, M, True, None),
    ("t12", "家事", "カーテンを洗う", -6, P, False, None),
    ("t13", "家事", "ゴミ出し（燃えないゴミ）", 2, M, False, None),
    ("t14", "その他", "保育園の書類を提出する", -2, M, True, None),
    ("t15", "その他", "車の点検を予約する", 3, P, False, None),
    ("t16", "買物", "電池（単3）を買う", 4, None, False, None),
    ("t17", "家事", "冷蔵庫の中を整理する", 6, P, False, None),
    ("t18", "その他", "実家への帰省の切符を取る", 20, M, True, None),
    ("t19", "買物", "ゴミ袋を買う", 0, None, False, 0),
    ("t20", "家事", "ベランダの掃除", -2, P, False, 0),
    ("t21", "買物", "トイレットペーパー", -5, M, False, 2),
    ("t22", "家事", "布団を干す", -9, P, False, 6),
    ("t23", "その他", "歯医者の予約", -30, M, True, 15),
    ("t24", "買物", "誕生日プレゼント", -120, P, False, 40),
]


def main():
    if "--reset" in sys.argv[1:]:
        return reset()
    families = call("GET", f"{DOCS}/families").get("documents", [])
    if not families:
        sys.exit("家族がない。先にアプリで家族を作ってください（parent@example.com）")
    fam = families[0]
    fid = last(fam)
    members = [v["stringValue"] for v in fam["fields"]["memberUids"]["arrayValue"].get("values", [])]
    me = next(u for u in members if u != PAPA_UID)
    names = {k: v["stringValue"] for k, v in fam["fields"]["memberNames"]["mapValue"]["fields"].items()}
    names[PAPA_UID] = "パパ"
    if PAPA_UID not in members:
        members.append(PAPA_UID)
    call("PATCH", f"{DOCS}/families/{fid}?updateMask.fieldPaths=memberUids&updateMask.fieldPaths=memberNames&updateMask.fieldPaths=changedAt", {"fields": {
        "memberUids": {"arrayValue": {"values": [S(u) for u in members]}},
        "memberNames": {"mapValue": {"fields": {k: S(v) for k, v in names.items()}}},
        "changedAt": ts(0)}})
    cats = {c["fields"]["name"]["stringValue"]: last(c) for c in call("GET", f"{DOCS}/families/{fid}/categories").get("documents", [])}
    cat = lambda key: next((i for n, i in cats.items() if key in n), next(iter(cats.values())))
    who = {M: me, P: PAPA_UID}
    for i, (id_, c, title, due, asg, imp, done) in enumerate(ITEMS):
        call("PATCH", f"{DOCS}/families/{fid}/todos/{id_}", {"fields": {
            "categoryId": S(cat(c)), "title": S(title), "note": S(""),
            "done": {"booleanValue": done is not None}, "doneAt": ts(done) if done is not None else NULL,
            "assigneeUid": S(who[asg]) if asg else NULL, "dueDate": S(day(due)) if due is not None else NULL,
            "important": {"booleanValue": imp}, "order": {"doubleValue": float(i)},
            "deleted": {"booleanValue": False}, "createdBy": S(me), "createdAt": ts(1), "updatedAt": ts(0)}})
    call("PATCH", f"{DOCS}/families/{fid}?updateMask.fieldPaths=changedAt", {"fields": {"changedAt": ts(0)}})
    print(f"家族 {fid} に、パパと TODO {len(ITEMS)} 件を入れた（基準日 {today}）。アプリで更新してください")


if __name__ == "__main__":
    if not HOST.startswith("http://127.0.0.1") or not PROJECT.startswith("demo-"):
        sys.exit("エミュレータ以外には使えない")
    main()

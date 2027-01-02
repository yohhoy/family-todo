# android/ で作業するとき

Compose のアプリと Glance のウィジェット。

- Gradle を直接使うときは `JAVA_HOME` と、`local.properties` が無ければ `ANDROID_HOME` が要る
- 画面を変えたら `scripts/screenshots.sh` で撮り、目で確かめる。E2E とスクリーンショットの画面操作は `androidTest/.../e2e/AppDriver.kt` にまとめてある
- 入力欄（`OutlinedTextField`）を足すときは、`colors = hintColors(<入力中の文字>)`（`ui/Components.kt`）を付ける。付けないと、未入力で欄の中に出る項目名が、入力した文字と同じような濃さに見える

## 作り方

- 判断を含む処理は、Firestore・WorkManager・Compose から切り離した純粋な関数にし、JVM の単体テストを付ける
  - 並び順: `data/Ordering.kt`
  - 端末での操作: `data/Edits.kt`
  - 項目の比較と写し: `data/TodoFields.kt`
  - 取得結果の取り込み: `sync/SyncEngine.kt` の `merged()`
  - 送信後の突き合わせ: `sync/Reconcile.kt`
  - 失敗した作業をやり直すか、ウィジェットの更新ボタンのやり直し: `sync/Retry.kt`
  - お知らせを出すかと中身: `notice/Notices.kt`
  - 共有された内容の分け方: `data/SharedText.kt`
- `TodoRepository`、`SyncEngine.doSync`、Worker（WorkManager）、画面は、上の関数を呼んで結果を書き込むだけにする
- 時刻と日付は引数で受け取る。判断を含む処理の中で `System.currentTimeMillis()` や `LocalDate.now()` を呼ばない（テストが実行時の時計に左右されないように）

## TODO に項目を足すとき

次をすべて直す。1つでも漏れると、その項目の変更が、送信後の突き合わせや取得のときに黙って消える。

1. `Field` と `TodoItem`（`data/Model.kt`）
2. `sameField` と `withFieldsOf`（`data/TodoFields.kt`）
3. `toTodo` と `toNewDocument`（`data/Firestore.kt`）
4. `TodoEdit` と `changesFrom`（編集できる項目なら）
5. `firebase/firestore.rules` とそのテスト
6. `LocalState` に入る値は既定値を持たせ、古い保存ファイルを読めるようにする（`LocalStoreTest` で確かめる）

## 同期の決まり（設計書11章）

- 操作はまず端末内（DataStore）を書き換え、Firestore へは変えた項目だけを書く。未送信の項目は `LocalState.pending` に記録する
- 取得で未送信の操作を消さない。最終的にどちらの値を残すかは、送信後の突き合わせ（`NotifyWorker` → `reconcile()`）で決める

## 落とし穴

- Glance の `ActionCallback` は、ブロードキャストを受けている間に動く。そこで長い処理（サーバーからの取得など）を待つと、ANR でアプリが終了させられる。長い処理は WorkManager に渡す
- Google Play 開発者サービスが応答しない環境（エミュレータの一部など）では、FCM のトピック登録が終わらない。取得処理がそこで止まらないよう、時間で打ち切っている
- E2E は猶予期間を最長の10秒にしてから操作する。遅いエミュレータでも、猶予期間の中で確かめ終えるため

# 家族共有TODOアプリ サーバー側セットアップ手順書

## この手順書について

設計書（`design.md`）の第2部に沿って、サーバー側をゼロから用意する手順をまとめる。Firebase（Sparkプラン）と Cloudflare Workers（無料プラン）だけを使い、どちらもカード登録をしない。なぜその設定にするかは設計書にあり、ここには画面の操作と設定値を書く。

署名鍵の SHA-1 を Firebase とAPIキーの両方に登録するため、署名鍵 → Firebase → Authentication → Firestore → FCM・サービスアカウント・APIキー → Workers → 動作確認 の順に進める。

### 前提

- 管理者が使う Google アカウント（Firebase の所有者になる。家族を作る人と同じでもよい）
- Cloudflare アカウント（無料。6章で作ってもよい）
- 両方のアカウントで、2段階認証を有効にしておく。どちらかを乗っ取られると、データベースや Worker を丸ごと操作されてしまうため
  - Google: 「Google アカウント → セキュリティ → 2段階認証プロセス」
  - Cloudflare: 管理画面右上の「My Profile → Authentication → Two-Factor Authentication」

## 0. 始める前に: 用語とツールの準備

Firebase も Cloudflare も初めて使う前提で書いている。

### 出てくる言葉

| 言葉 | 意味 |
| --- | --- |
| Google Cloud | Firebase の土台になっているクラウド。Firebase のプロジェクトは Google Cloud にも現れ、サービスアカウントや APIキーはこちらのコンソールで設定する |
| Spark プラン | Firebase の無料プラン。上限を超えると止まるだけで、請求は来ない。Blaze プラン（従量課金）は使わない |
| サービスアカウント | プログラム用の Google のアカウント。「鍵」（JSONファイル）を持った人は誰でもこのアカウントとして操作できるので、厳重に扱う |
| APIキー | アプリが Firebase に接続するときに使う識別用の文字列。秘密の値ではないが、悪用を防ぐため使えるアプリを制限する |
| 署名鍵と SHA-1 | APK に付ける電子署名の鍵と、その鍵の指紋（SHA-1、SHA-256）。指紋を Firebase に登録すると、自分のアプリから Googleサインインできるようになる |

### 作業用PCに入れるもの

- Android Studio: 同梱の JDK に、1章で使う `keytool` が入っている。「コマンドが見つからない」と出たら、次の場所をフルパスで指定する
  - Windows: `C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe`
  - Mac: `/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool`
- Node.js（LTS 版）: Firebase CLI と Cloudflare の Wrangler を動かすのに使う。`node -v` でバージョン番号が表示されれば準備できている

Windows の PowerShell で「このシステムではスクリプトの実行が無効になっている」というエラーが出たら、`npx.cmd` のように後ろに `.cmd` を付けて打つ。

### 作業中に控える値

パスワードと鍵ファイルは、ほかの値とは別にパスワードマネージャーなどへ保管する。

| 値 | 出てくる章 | 使う場所 |
| --- | --- | --- |
| パッケージ名 | 1章 | Firebase の登録、APIキーの制限 |
| 署名鍵の SHA-1 と SHA-256 | 1章 | Firebase の登録、APIキーの制限（SHA-1 だけ） |
| プロジェクト ID | 2章 | Firebase CLI、Workers の設定 |
| サービスアカウントの鍵（JSON） | 5章 | Workers のシークレット（登録したらPCから消す） |
| Workers の URL | 6章 | アプリから `/notify` などを呼ぶ |

## 1. 署名鍵を作り SHA-1 を控える

⚠️ **鍵かパスワードをなくすと、アプリを上書き更新できなくなる。** 安全に保管する（設計書14章）。

1. 署名鍵（キーストア）を作る。ファイル名は `family-todo-release.jks`、別名（alias）は `release` とする。

```
keytool -genkeypair -v -keystore family-todo-release.jks -alias release -keyalg RSA -keysize 4096 -validity 10000
```

実行すると、次の順に聞かれる。

- キーストアのパスワード（2回）: 打っても画面には表示されない
  - パスワードマネージャーで作った20文字以上のランダムな文字列にする（最低は6文字だが、短いとキーストアが漏れたときに破られやすい）
  - 忘れると鍵が使えなくなるので、すぐにパスワードマネージャーに控える
- 姓名、組織単位、組織名、市区町村、都道府県、国コード: 家族内で使うだけなので、名前だけ入れて残りは空欄のまま Enter でよい。国コードは `JP`
- 最後に「…でよろしいですか。」と聞かれたら `はい` と打つ（英語で聞かれたら `yes`）

2. 鍵の指紋を表示し、SHA1 と SHA256 の値を控える。

```
keytool -list -v -keystore family-todo-release.jks -alias release
```

パスワードを入れると「証明書のフィンガプリント」の下に `SHA1:` と `SHA256:` の行が出る。`AB:CD:12:…` のような値を、コロンごとそのまま控える。

3. 開発中に Android Studio から入れるデバッグ版でもサインインできるよう、デバッグ用の鍵の SHA-1 も控える（パスワードは `android`）。

```
keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android
```

デバッグ用の鍵についての補足:

- Android Studio で一度アプリをビルドすると自動で作られる
- まだアプリを作っていなければ、この手順は飛ばす。アプリを初めてビルドしたあとに、2章のフィンガープリント追加と、5章の APIキーへの追加を行えばよい
- Windows の PowerShell では、`~/.android/debug.keystore` を `$env:USERPROFILE\.android\debug.keystore` に置き換える

4. キーストアとパスワードは、リポジトリに入れず、パスワードマネージャーなど2か所以上に保管する。

アプリのパッケージ名（`applicationId`）は `jp.yoh.android.familytodo`。この後の Firebase 登録と APIキーの制限で使う。配布後は変えられない。

## 2. Firebase プロジェクトを作り Android アプリを登録する

### プロジェクトの作成

1. Firebase コンソール（console.firebase.google.com）を管理者の Google アカウントで開き、「プロジェクトを作成」を選ぶ。
2. プロジェクト名を入れる。名前は `family-todo` とする。表示されたプロジェクト ID（例: `family-todo-xxxxx`）を控える。Firebase CLI と Workers の設定で使う。公開リポジトリには載せない（理由は8章）。後から変えられないので、氏名などの個人情報を入れない。
3. Google アナリティクスは使わないので、無効にする。
4. 作成後、左下のプランが「Spark」になっていることを確かめる。

Gemini in Firebase などの追加機能は、聞かれても無効のままにする。

⚠️ **「アップグレード」や「Blaze」と書かれたボタンは、この手順では一度も押さない。**

### Android アプリの登録

1. プロジェクトの概要で Android のアイコンを選ぶ。
2. パッケージ名に 1章で決めた値（`jp.yoh.android.familytodo`）を入れる。アプリのニックネームは任意。
3. 「デバッグ用の署名証明書 SHA-1（省略可）」の欄に、署名鍵（本番用）の SHA-1 を入れて登録する。Googleサインインに必要なので、省略しない。「Firebase SDK の追加」の説明は読み飛ばしてよい。
4. `google-services.json` は3章でダウンロードするので、ここでは飛ばす。
5. 「プロジェクトの設定 → 全般 → マイアプリ」で、このアプリに「フィンガープリントを追加」から次を足す。
   - 署名鍵の SHA-256
   - 開発中はデバッグ用の鍵の SHA-1

## 3. Authentication で Google サインインだけを有効にする

理由は設計書14章「配布と無料枠の消費対策」。

1. Firebase コンソールの「Authentication」で「始める」を選ぶ。
2. 「Sign-in method」で「Google」を選び、有効にする。プロジェクトのサポートメールには管理者のアドレスを選んで保存する。
3. 同じ画面で、Google 以外のプロバイダ（メール／パスワード、電話番号、匿名など）がすべて「無効」になっていることを確かめる。
4. 「プロジェクトの設定 → 全般 → マイアプリ」で `google-services.json` をダウンロードし、リポジトリの `android/app/` フォルダに置く。アプリがサインインに使うウェブクライアント ID は、Google を有効にしたあとのファイルにだけ入る。
5. 「設定 → ユーザーアカウントのリンク」は既定の「同じメールアドレスのアカウントを1つにまとめる」のままでよい。
6. OAuth 同意画面は「テスト中」のままでよい。テストユーザーの登録も要らない。

## 4. Firestore を作り、ルールとインデックスを入れる

データベースはコンソールで作り、セキュリティルールとインデックスは Firebase CLI でリポジトリのファイルから入れる。

### データベースの作成

1. Firebase コンソールの「Firestore Database」で「データベースを作成」を選ぶ。
2. エディションを選ぶ画面が出たら Standard を選ぶ。データベース ID は `(default)` のままにする。
3. ロケーションは `asia-northeast1`（東京）を選ぶ。⚠️ **後から変えられない。**
4. 「本番環境モードで開始」（すべての読み書きを拒否）を選んで作成する。テストモードは誰でも書き込めるので使わない。

コレクション（`users`、`families`、`invites`）は、アプリと Workers が作るので、手で作らない。

### ルールとインデックスを反映する

リポジトリの `firebase/` フォルダで次を実行する。Firebase CLI は `npm install` でこのフォルダに入る。

```
npm install
npx firebase login
npx firebase use --add
npm run deploy
```

- `npx firebase login`: ブラウザが開くので、管理者の Google アカウントで許可する。Gemini や利用状況の送信について聞かれたら、n（いいえ）にする
- `npx firebase use --add`: 2章で作ったプロジェクトを選び、別名（alias）は `default` とする。結果は `firebase/.firebaserc` に入り、コミットしない。別の PC や worktree では、もう一度実行する
- `npm run deploy`: `firestore.rules`（設計書14章）と `firestore.indexes.json`（設計書13章）を反映する。どちらかを変えたときも、このコマンドで入れ直す

反映後、コンソールの「ルール」タブで内容が入っていること、「インデックス」タブで `todos` の `(done, doneAt)` が「有効」になることを確かめる。インデックスは作成中の表示が数分続くことがある。

アプリの実行時に「インデックスが必要」というエラーが出たら、その内容を `firestore.indexes.json` に足して反映する。

## 5. FCM・サービスアカウント・APIキーを設定する

Workers が FCM で通知を送り Firestore を操作できるようにし、アプリの APIキーをこのアプリ専用に絞る。

Google Cloud コンソール（console.cloud.google.com）の開き方:

- Firebase と同じ Google アカウントで開き、画面上部のプロジェクト選択で 2章のプロジェクトを選ぶ
- 左上の検索欄に画面名（「サービスアカウント」など）を入れるとたどり着きやすい
- 「課金を有効にする」「無料トライアルを開始」などの案内が出ても、この手順では使わないので閉じてよい

### FCM（HTTP v1 API）が使えるか確かめる

1. Firebase コンソールの「プロジェクトの設定 → Cloud Messaging」タブを開く。
2. 「Firebase Cloud Messaging API（V1）」が「有効」になっていることを確かめる。新しいプロジェクトでは最初から有効になっている。無効なら、その行のメニューから Google Cloud の画面を開き「有効にする」を押す。

トピックへの登録はアプリが行うため、サーバー側でトピックを作る作業はない。

### Workers 用のサービスアカウントを作る

Workers が Firestore と FCM を操作するための鍵を作る（設計書12章）。Firebase が最初から作る `firebase-adminsdk-…` というサービスアカウントは権限が広いので、Workers には使わない。

1. Google Cloud コンソールで「IAM と管理 → サービスアカウント」を開き、「サービスアカウントを作成」を押す。
2. 名前に `family-todo-workers` と入れる。ID は自動で入る。「作成して続行」を押す。
3. 「ロールを選択」で次の2つを追加する（検索欄に名前を入れると出る）。他のロールは付けない。
   - Cloud Datastore ユーザー（`roles/datastore.user`。Firestore の読み書き）
   - Firebase Cloud Messaging API 管理者（`roles/firebasecloudmessaging.admin`。通知の送信）
4. 次の「プリンシパルへのアクセス」は何も入れず「完了」を押す。
5. 一覧から `family-todo-workers` を開き、「鍵」タブ →「鍵を追加」→「新しい鍵を作成」→ JSON を選んで「作成」を押す。JSON ファイルが1つダウンロードされる。

⚠️ この JSON ファイルが「鍵」で、**持っている人は誰でもデータベース全体を操作できる。**

- メールやチャットで送らない。コードのフォルダやリポジトリに入れない
- 6章で Workers のシークレットに登録したら、PC から消し、ゴミ箱も空にする。予備は持たず、なくしたら新しい鍵を作って登録し直す
- 漏れたおそれがあるときは、「鍵」タブでその鍵を削除し、新しい鍵を作って Workers に登録し直す
  - 発行済みのアクセストークンは、鍵を削除しても最長1時間ほど使える。すぐに止めるなら、サービスアカウントを1時間以上無効にする（その間は Worker も止まる）

鍵の作成で「組織のポリシーにより無効」というエラーが出たら、会社などの管理下にある Google アカウントで作業している可能性が高い。個人の Google アカウントでプロジェクトを作り直す。

### APIキーをこのアプリに限定する

家族以外の人が APIキーを持ち出して無料枠を使うのを防ぐ（設計書14章）。

1. Google Cloud コンソールで「API とサービス → 認証情報」を開く。
2. APIキーの一覧にある「Android key (auto created by Firebase)」を開く。`google-services.json` の `current_key` と同じ値かを確かめる。
3. 「アプリケーションの制限」で「Android アプリ」を選び、「項目を追加」で次を登録する。
   - パッケージ名（`jp.yoh.android.familytodo`）と署名鍵の SHA-1
   - 開発中は、同じパッケージ名とデバッグ用の鍵の SHA-1 も
4. 「API の制限」で「キーを制限」を選び、アプリ（Firebase の SDK）が使う次の5つだけにチェックを入れ、ほかは外す。
   - Identity Toolkit API: サインイン
   - Token Service API: サインインしたままにするためのトークン更新
   - Cloud Firestore API: TODO の読み書き
   - Firebase Installations API: 通知の登録に使う端末ごとの ID
   - FCM Registration API: 通知を受け取るための登録
5. 「保存」を押す。反映まで数分かかることがある。
6. 7章の動作確認で、サインイン、TODO の追加、通知が届くことを確かめる。
   - どれかが失敗したら、Android Studio の Logcat に「`API_KEY_SERVICE_BLOCKED`」や「`are blocked`」という文字が出ていないかを見る
   - 出ていれば、その行に書かれた API を 4 の一覧に足して保存する

#### Browser key の制限

同じ一覧の「Browser key (auto created by Firebase)」は、このアプリでは使わない。Firebase の一部の機能が使うことがあるので削除はせず、使える範囲を最小にしておく。

1. 「Browser key (auto created by Firebase)」を開く。
2. 「アプリケーションの制限」で「ウェブサイト」を選び、「項目を追加」で `https://プロジェクトID.firebaseapp.com/*` だけを登録する。プロジェクト ID は 2章で控えた値（`family-todo` の後ろに数字が付いていることがある）。
3. 「API の制限」で「キーを制限」を選び、Identity Toolkit API と Token Service API だけにチェックを入れて「保存」を押す。

#### リリース後

デバッグ版を使わなくなったら、デバッグ用の SHA-1 を APIキーと Firebase のフィンガープリントから外す。

## 6. Cloudflare Workers を用意する

リポジトリの `worker/` にある Worker `family-todo-workers`（設計書12章）を公開し、鍵を登録する。

### アカウントと `workers.dev` のサブドメイン

1. dash.cloudflare.com でメールアドレスとパスワードを入れてアカウントを作る。届いた確認メールのリンクを開く。カードの登録は要らない。
2. 左のメニューの「Workers & Pages」を開く。初回は `workers.dev` のサブドメイン（URL の一部になる名前。例: `yourname.workers.dev`）を決めるよう求められるので、好きな名前を入れる。
3. プランが「Free」のままであることを確かめる。「Workers Paid」への切り替えはしない。

### 準備と設定

`worker/` で、必要なものを入れて Cloudflare にサインインする。ブラウザが開くので「許可」を押す。

```
npm install
npx wrangler login
```

### 一度公開してから鍵を登録する

シークレット（秘密の設定値）は公開済みの Worker に登録するので、先に公開する。プログラムを変えたときも、同じコマンドで公開し直す。

```
npm run deploy
```

最後に `https://family-todo-workers.（サブドメイン）.workers.dev` のような URL が出る。ブラウザで開いて `{"error":"not_found"}` と出れば公開できている（トップの URL には何も置いていない）。この URL を控える。

次に、シークレットを登録する。

| 名前 | 中身 |
| --- | --- |
| `FIREBASE_PROJECT_ID` | 2章で控えたプロジェクト ID |
| `GCP_SERVICE_ACCOUNT_JSON` | 5章でダウンロードしたサービスアカウントの JSON ファイルの中身すべて |
| `ALLOWED_EMAILS` | 家族を作ってよい Google アカウントのメールアドレス。複数ならカンマ区切り、すべて小文字 |

Mac では、ファイルの場所を実際のものに置き換えて次を実行する。

```
npx wrangler secret put FIREBASE_PROJECT_ID
npx wrangler secret put GCP_SERVICE_ACCOUNT_JSON < ~/Downloads/鍵ファイル名.json
npx wrangler secret put ALLOWED_EMAILS
```

Windows の PowerShell では `<` が使えないので、次のように渡す。

```
npx wrangler secret put FIREBASE_PROJECT_ID
Get-Content "$HOME\Downloads\鍵ファイル名.json" -Raw | npx wrangler secret put GCP_SERVICE_ACCOUNT_JSON
npx wrangler secret put ALLOWED_EMAILS
```

`FIREBASE_PROJECT_ID` と `ALLOWED_EMAILS` は入力を促されるので、値を打って Enter を押す。

登録できたかは次で確かめる（名前だけが表示され、中身は表示されない）。

```
npx wrangler secret list
```

確かめたら、鍵ファイルを PC から消し、ゴミ箱も空にする。

### プログラムを変えるときの注意

Workers の無料プランは、1回の呼び出しで使える CPU 時間が短い（10ミリ秒程度。通信の待ち時間は含まない）。署名の計算を毎回繰り返さないよう、アクセストークンと公開鍵は有効期限まで使い回す。

### 動きを見る

公開中のログは `npx wrangler tail` でその場で見られる。定期実行は、管理画面の Worker の「設定 → トリガー」に `0 18 * * *` が出ていれば登録できている。公開してから反映されるまで、最大で15分ほどかかる。

#### 手元で動かすときのシークレット

手元の `npx wrangler dev` は、`wrangler secret put` で登録した値を使わず、`worker/` フォルダの `.dev.vars` というファイルから読む。鍵を PC に残さない方針なので、手元で試す間だけ別の鍵を作る。

1. 5章の手順で別の鍵を作る。
2. `worker/.dev.vars.example` をコピーして `.dev.vars` を作り、次の3つを書く。
   - `FIREBASE_PROJECT_ID`
   - `GCP_SERVICE_ACCOUNT_JSON`（JSON を1行にまとめ、全体を `'` で囲む）
   - `ALLOWED_EMAILS`
3. 試し終わったら `.dev.vars` を消し、その鍵を「鍵」タブで削除する。

#### 定期実行を手元で試す

1. `npx wrangler dev --test-scheduled` を実行したままにする。
2. ブラウザで `http://localhost:8787/cdn-cgi/local/scheduled` を開く。

⚠️ **手元でも本番の Firestore を操作する**ので、データが入ってからは注意する。

## 7. アプリへの引き渡し、動作確認、運用

### アプリの実装に渡すもの

| もの | 入れる場所 |
| --- | --- |
| `google-services.json`（3章） | リポジトリの `android/app/` フォルダ |
| Workers の URL（6章） | `android/local.properties` の `familytodo.workerBaseUrl` |
| 署名鍵の場所とパスワード（1章） | `android/keystore.properties` |

`local.properties` と `keystore.properties` の書き方は `docs/development.md` の「アプリのビルド」にある。どちらもコミットしない。`keyPassword` には、キーストアと同じパスワードを書く。

### サーバー側だけで確かめること

- [ ] Authentication の Sign-in method で、有効なのが Google だけである
- [ ] Firestore の「ルール」タブの内容が、`firebase/firestore.rules` と同じである
- [ ] 「ルール」タブの「ルール プレイグラウンド」で、未認証のまま `families/test` を get すると拒否される
- [ ] 同じルール プレイグラウンドで「認証済み」をオンにし、適当な UID を入れて `families/test` を get しても拒否される（家族のメンバーでない人は読めない）
- [ ] Firestore の「インデックス」タブで `todos` の `(done, doneAt)` が有効である
- [ ] サービスアカウント `family-todo-workers` のロールが2つだけである（Google Cloud の「IAM」画面で確かめる）
- [ ] 同じ「IAM」画面で、知らないアカウントに「オーナー」や「編集者」が付いていない
- [ ] Android key にアプリの制限（パッケージ名と SHA-1）と API の制限（5つ）が付き、Browser key も制限されている
- [ ] `npx wrangler secret list` に `FIREBASE_PROJECT_ID`、`GCP_SERVICE_ACCOUNT_JSON`、`ALLOWED_EMAILS` が出る
- [ ] Worker のトリガーに `0 18 * * *` が出ている
- [ ] Firebase も Cloudflare も無料プランのままで、課金アカウントやカードが登録されていない

### アプリと合わせて確かめること

`docs/test-plan.md` の「手動チェックリスト」を行う。`npx wrangler tail` を動かしておくと、アプリから Worker が呼ばれたことも見える。

- [ ] Cloudflare の Worker の画面で、CPU 時間が10ミリ秒に収まっている（設計書16章）

### 家族に配る前に、アプリを Google に登録する

Google の開発者確認（2027年以降に世界へ広がる予定。日本の開始日は公式ページに見つからない）に備える（設計書14章）。

1. Android Developer Console で、小規模配布用（limited distribution）のアカウントを作る。無料で、公的な身分証は要らない。2段階認証と、氏名と住所を入れた Google の支払いプロファイルが要る。
2. パッケージ名 `jp.yoh.android.familytodo` を登録する。1章の鍵で署名した APK を出して、自分のアプリだと示す。
3. 家族の端末を登録する。QR コードかリンクを端末で開き、承認してもらう（50台まで）。

### 運用で行うこと

- 作業のあとはログアウトする: 設定や公開が終わったら `npx wrangler logout`（`worker/`）と `npx firebase logout`（`firebase/`）を実行する
  - PC にログインが残っていると、PC を乗っ取られたときに Worker を書き換えられ、登録した鍵を抜き出されるおそれがある
- 家族を作れる人を変える: `npx wrangler secret put ALLOWED_EMAILS` で全体を入れ直す。参加するだけの家族は入れなくてよい（招待コードで参加する）
- メンバーを外す: 設計書13章「メンバーの削除・脱退」の手順で行う。`uid` は Authentication の「ユーザー」タブでメールアドレスから調べられる
- 無料枠の消費を見る: 見込みと上限は設計書16章
  - Firestore の「使用状況」タブ: 読み取り・書き込みの回数
  - Cloudflare の Worker の画面: リクエスト数
- サービスアカウントの鍵を差し替える: 5章の手順で新しい鍵を作り、6章の手順で `GCP_SERVICE_ACCOUNT_JSON` を入れ直してから、古い鍵を削除する

## 8. 根拠にした公式資料

2026-12-19 に確認。

- 署名鍵（1章）: 推奨の鍵長は見つからない。[公式の例](https://developer.android.com/build/building-cmdline)は RSA 2048、[Google Play が作る鍵](https://support.google.com/googleplay/android-developer/answer/9842756)は 4096 なので、長いほうに合わせた
- `.firebaserc` と `google-services.json`: オープンソースでは、コミットしないことを勧めている（[CLI](https://firebase.google.com/docs/cli)、[設定ファイル](https://firebase.google.com/docs/projects/learn-more)）。プロジェクト ID は秘密の値ではないが、これに合わせてリポジトリに載せない
- APIキーとサービスアカウントの鍵: APIキーは秘密ではないが、使う API だけに制限する。サービスアカウントの鍵は秘密にする（[チェックリスト](https://firebase.google.com/support/guides/security-checklist)）
- テストユーザー（3章）: 名前、メールアドレス、プロフィールだけを使うなら、登録は要らない（[OAuth 同意画面](https://support.google.com/cloud/answer/15549945)）
- 鍵の削除（5章）: 発行済みのアクセストークンは失効しない（[サービスアカウントの鍵](https://docs.cloud.google.com/iam/docs/keys-create-delete)）
- アプリの登録（7章）: [開発者確認](https://developer.android.com/developer-verification)、[小規模配布](https://developer.android.com/developer-verification/guides/limited-distribution)、[FAQ](https://developer.android.com/developer-verification/guides/faq)
- Workers（6章）: [CPU 時間の上限](https://developers.cloudflare.com/workers/platform/limits/)、[定期実行の反映時間](https://developers.cloudflare.com/workers/configuration/cron-triggers/)

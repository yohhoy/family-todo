# 家族共有TODOアプリ サーバー側セットアップ手順書

## この手順書について

設計書（`design.md`）の第2部に沿って、サーバー側をゼロから用意する手順をまとめる。Firebase（Sparkプラン）と Cloudflare Workers（無料プラン）だけを使い、どちらもカード登録をしない。なぜその設定にするかは設計書にあり、ここには画面の操作と設定値を書く。

### 全体の流れ

前の章で作ったものを次の章で使うので、上から順に進める。

| 章 | やること | できるもの |
| --- | --- | --- |
| 0 | 用語の確認とツールの準備 | `keytool` と Node.js が使える PC |
| 1 | 署名鍵を作る | キーストア、SHA-1 と SHA-256 |
| 2 | Firebase プロジェクトを作り、アプリを登録する | プロジェクト ID |
| 3 | Google サインインを有効にする | `google-services.json` |
| 4 | Firestore を作り、ルールとインデックスを入れる | データベース |
| 5 | サービスアカウントを作り、APIキーを制限する | サービスアカウントの鍵（JSON） |
| 6 | Cloudflare Workers を公開し、鍵を登録する | Workers の URL |
| 7 | 動作確認、リリース版の導入、運用 | 家族に配れるアプリ |

途中で失敗したら、8章「うまくいかないとき」を見る。

### 書き方の決まり

- ⚠️ は、やり直せない操作か、間違えると危険な操作
- 「A → B → C」は、画面のメニューをたどる順番
- `<プロジェクトID>` のような `< >` の部分は、`< >` ごと自分の値に置き換える
- コマンドは、特に書いていなければ macOS のターミナル用。フォルダはリポジトリの一番上から書く

コンソールの画面は変わることがある。メニューの名前が違うときは、画面の検索欄で探す。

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
| キーストア | 署名鍵を入れておくファイル（`.jks`） |
| シークレット | Worker に登録する秘密の設定値。登録したあとは、中身を表示できない |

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
| パッケージ名（`jp.yoh.android.familytodo`） | 1章 | Firebase の登録、APIキーの制限 |
| 署名鍵の SHA-1 と SHA-256 | 1章 | Firebase の登録、APIキーの制限（SHA-1 だけ） |
| プロジェクト ID | 2章 | Firebase CLI、Workers の設定、Browser key の制限 |
| サービスアカウントの鍵（JSON） | 5章 | Workers のシークレット（登録したらPCから消す） |
| Workers の URL | 6章 | アプリから `/notify` などを呼ぶ |

## 1. 署名鍵を作り SHA-1 を控える

⚠️ **鍵かパスワードをなくすと、アプリを上書き更新できなくなる。** 安全に保管する（設計書14章）。

アプリのパッケージ名（`applicationId`）は `jp.yoh.android.familytodo`。この後の Firebase 登録と APIキーの制限で使う。配布後は変えられない。

### 本番用の鍵を作る

1. 署名鍵（キーストア）を作る。ファイル名は `family-todo-release.jks`、別名（alias）は `release` とする。

   ```bash
   keytool -genkeypair -v -keystore family-todo-release.jks -alias release -keyalg RSA -keysize 4096 -validity 10000
   ```

2. 聞かれた順に答える。

   | 聞かれること | 答え方 |
   | --- | --- |
   | キーストアのパスワード（2回） | パスワードマネージャーで作った20文字以上のランダムな文字列。打っても画面には表示されない |
   | 姓名、組織単位、組織名、市区町村、都道府県 | 家族内で使うだけなので、名前だけ入れて残りは空欄のまま Enter でよい |
   | 国コード | `JP` |
   | 「…でよろしいですか。」 | `はい`（英語で聞かれたら `yes`） |

   - パスワードの最低は6文字だが、短いとキーストアが漏れたときに破られやすい
   - 鍵だけのパスワードは聞かれない。今の `keytool` が作る形式（PKCS12）では、キーストアと同じパスワードになる

3. パスワードを、すぐにパスワードマネージャーに控える。忘れると鍵が使えなくなる。

4. キーストアとパスワードを、パスワードマネージャーなど2か所以上に保管する。リポジトリには入れない。

### 本番用の鍵の指紋を控える

1. 鍵の指紋を表示する。

   ```bash
   keytool -list -v -keystore family-todo-release.jks -alias release
   ```

2. 「証明書のフィンガプリント」の下の `SHA1:` と `SHA256:` の値を控える。`AB:CD:12:…` のような値を、コロンごとそのまま控える。

### デバッグ用の鍵の指紋を控える

開発中に Android Studio から入れるデバッグ版でも、サインインできるようにする。

デバッグ用の鍵は、Android Studio で一度アプリをビルドすると自動で作られる。まだビルドしていなければ、ここは飛ばす。初めてビルドしたあとにこの指紋を控え、2章のフィンガープリントと5章の APIキーに足す。

1. 指紋を表示し、`SHA1:` の値を控える。

   ```bash
   keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android
   ```

   Windows の PowerShell では、`~/.android/debug.keystore` を `$env:USERPROFILE\.android\debug.keystore` に置き換える。

## 2. Firebase プロジェクトを作り Android アプリを登録する

⚠️ **「アップグレード」や「Blaze」と書かれたボタンは、この手順では一度も押さない。**

### プロジェクトの作成

1. Firebase コンソール（console.firebase.google.com）を管理者の Google アカウントで開き、「プロジェクトを作成」を選ぶ。
2. プロジェクト名に `family-todo` と入れる。
3. 名前の下に表示されたプロジェクト ID（例: `family-todo-xxxxx`）を確かめ、控える。
   - ⚠️ 後から変えられない。氏名などの個人情報を入れない
   - 公開リポジトリには載せない（理由は9章）
4. Google アナリティクスは使わないので、無効にする。Gemini in Firebase などの追加機能も、聞かれたら無効のままにする。
5. 作成後、左下のプランが「Spark」になっていることを確かめる。

プロジェクト ID をあとで調べるには、次のどちらかを見る。

- Firebase コンソールの「プロジェクトの設定 → 全般」の「プロジェクト ID」
- Google Cloud コンソール右上のアイコンから開く Cloud Shell で、`gcloud projects list` を実行して出る `PROJECT_ID` の列

### Android アプリの登録

⚠️ **本番用の鍵の SHA-1 と SHA-256 は、3章で `google-services.json` をダウンロードする前に登録する。** 本番用の SHA-1 がないと、デバッグ版ではサインインできても、リリース版では失敗する。

1. プロジェクトの概要で Android のアイコンを選ぶ。
2. パッケージ名に `jp.yoh.android.familytodo` を入れる。アプリのニックネームは任意。
3. 「デバッグ用の署名証明書 SHA-1（省略可）」の欄に、**本番用の鍵の SHA-1** を入れて登録する。欄の名前には「デバッグ用」「省略可」とあるが、Googleサインインに必要なので省略しない。
4. `google-services.json` のダウンロードと「Firebase SDK の追加」の説明は、何もせずに先へ進む。ファイルは3章でダウンロードする。
5. 「プロジェクトの設定 → 全般 → マイアプリ」で、このアプリの「フィンガープリントを追加」から次を足す。
   - 本番用の鍵の SHA-256
   - 開発中は、デバッグ用の鍵の SHA-1 も
6. フィンガープリントの一覧に、本番用の SHA-1 と SHA-256 が両方あることを確かめる。

## 3. Authentication で Google サインインだけを有効にする

理由は設計書14章「配布と無料枠の消費対策」。

1. Firebase コンソールの「Authentication」で「始める」を選ぶ。
2. 「Sign-in method」で「Google」を選び、有効にする。
3. プロジェクトのサポートメールに管理者のアドレスを選び、保存する。
4. 同じ画面で、Google 以外のプロバイダ（メール／パスワード、電話番号、匿名など）がすべて「無効」になっていることを確かめる。
5. 「プロジェクトの設定 → 全般 → マイアプリ」で `google-services.json` をダウンロードし、リポジトリの `android/app/` フォルダに置く。
   - Google を有効にする前のファイルは使わない。アプリがサインインに使うウェブクライアント ID は、有効にしたあとのファイルにだけ入る
   - あとでフィンガープリントを足したときは、ダウンロードし直して置き換える

次の2つは、既定のまま変えなくてよい。

- Authentication の「設定 → ユーザーアカウントのリンク」: 「同じメールアドレスのアカウントを1つにまとめる」
- OAuth 同意画面の公開ステータス: 「テスト中」。テストユーザーの登録も要らない
  - 場所は、Google Cloud コンソールの「Google Auth Platform → 対象（Audience）」
  - テストユーザーが要らないのは、このアプリが名前、メールアドレス、プロフィールだけを使うため

## 4. Firestore を作り、ルールとインデックスを入れる

データベースはコンソールで作り、セキュリティルールとインデックスは Firebase CLI でリポジトリのファイルから入れる。

### データベースの作成

1. Firebase コンソールの左のメニューで「Databases & Storage → Firestore」を開き、「データベースを作成」を選ぶ。
2. エディションを選ぶ画面が出たら Standard を選ぶ。データベース ID を聞かれたら `(default)` のままにする。
3. ロケーションは `asia-northeast1`（東京）を選ぶ。⚠️ **後から変えられない。**
4. 「本番環境モードで開始」（すべての読み書きを拒否）を選んで作成する。テストモードは誰でも書き込めるので使わない。

コレクション（`users`、`families`、`invites`）は、アプリと Workers が作るので、手で作らない。

### ルールとインデックスを反映する

1. リポジトリの `firebase/` フォルダで、必要なものを入れる。Firebase CLI もこのフォルダに入る。

   ```bash
   npm install
   ```

2. Firebase にログインする。ブラウザが開くので、管理者の Google アカウントで許可する。Gemini や利用状況の送信について聞かれたら、n（いいえ）にする。

   ```bash
   npx firebase login
   ```

3. 使うプロジェクトを選ぶ。2章で作ったプロジェクトを選び、別名（alias）は `default` とする。

   ```bash
   npx firebase use --add
   ```

   結果は `firebase/.firebaserc` に入り、コミットしない。別の PC や worktree では、もう一度実行する。

4. `firestore.rules`（設計書14章）と `firestore.indexes.json`（設計書13章）を反映する。どちらかを変えたときも、このコマンドで入れ直す。

   ```bash
   npm run deploy
   ```

5. コンソールの Firestore で、反映されたことを確かめる。
   - 「ルール」タブに、`firestore.rules` の内容が入っている
   - 「インデックス」タブで、`todos` の `(done, doneAt)` が「有効」になる（作成中の表示が数分続くことがある）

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

Workers が Firestore と FCM を操作するためのアカウントを作る（設計書12章）。Firebase が最初から作る `firebase-adminsdk-…` というサービスアカウントは権限が広いので、Workers には使わない。

1. Google Cloud コンソールで「IAM と管理 → サービスアカウント」を開き、「サービスアカウントを作成」を押す。
2. 名前に `family-todo-workers` と入れ、「作成して続行」を押す。ID は自動で入る。
3. 「ロールを選択」で次の2つを追加する。検索欄にロール ID を入れて探す。他のロールは付けない。

   | ロール ID | 名前 | 用途 |
   | --- | --- | --- |
   | `roles/datastore.user` | Cloud Datastore ユーザー | Firestore の読み書き |
   | `roles/firebasecloudmessaging.admin` | Firebase Cloud Messaging **API** 管理者 | 通知の送信 |

   ⚠️ 名前に「API」が付かない「Firebase Cloud Messaging 管理者」（`roles/firebasenotifications.admin`）は、非推奨の別のロールなので選ばない。名前が似ているので、ロール ID で見分ける。

4. 次の「プリンシパルへのアクセス」は何も入れず「完了」を押す。

### サービスアカウントの鍵を作る

⚠️ ここでダウンロードする JSON ファイルが「鍵」で、**持っている人は誰でもデータベース全体を操作できる。** メールやチャットで送らない。コードのフォルダやリポジトリに入れない。

1. サービスアカウントの一覧から `family-todo-workers` を開き、「鍵」タブを選ぶ。
2. 「鍵を追加 → 新しい鍵を作成」で JSON を選び、「作成」を押す。JSON ファイルが1つダウンロードされる。
3. 6章で Workers のシークレットに登録したら、PC から消し、ゴミ箱も空にする。

予備の鍵は持たない。なくしたとき、漏れたおそれがあるときは、7章「サービスアカウントの鍵を差し替える」を行う。

発行済みのアクセストークンは、鍵を削除しても最長1時間ほど使える。すぐに止めるなら、サービスアカウントを1時間以上無効にする（その間は Worker も止まる）。

### Android key をこのアプリに限定する

家族以外の人が APIキーを持ち出して無料枠を使うのを防ぐ（設計書14章）。

1. Google Cloud コンソールで「API とサービス → 認証情報」を開く。
2. APIキーの一覧にある「Android key (auto created by Firebase)」を開く。`google-services.json` の `current_key` と同じ値かを確かめる。
3. 「アプリケーションの制限」で「Android アプリ」を選び、「項目を追加」で次を登録する。
   - パッケージ名（`jp.yoh.android.familytodo`）と本番用の鍵の SHA-1
   - 開発中は、同じパッケージ名とデバッグ用の鍵の SHA-1 も
4. 「API の制限」で「キーを制限」を選び、アプリ（Firebase の SDK）が使う次の5つだけにチェックを入れ、ほかは外す。

   | API | 用途 |
   | --- | --- |
   | Identity Toolkit API | サインイン |
   | Token Service API | サインインしたままにするためのトークン更新 |
   | Cloud Firestore API | TODO の読み書き |
   | Firebase Installations API | 通知の登録に使う端末ごとの ID |
   | FCM Registration API | 通知を受け取るための登録 |

5. 「保存」を押す。反映まで数分かかることがある。

制限が足りているかは、7章の動作確認で、サインイン、TODO の追加、通知が届くことを見て確かめる。

公式の表では、この5つのほかに Firebase Management API と Cloud Logging API も「すべての製品」に要るとされている。2026-12-21 には、5つだけでサインインと家族の作成ができたので、足していない。

### Browser key を制限する

⚠️ 忘れやすい手順。使わないキーだが、初期状態ではどのウェブサイトからも使え、Firebase 関連の API が約27個許可されている。

このアプリでは使わない「Browser key (auto created by Firebase)」を、最小の範囲に絞る。Firebase の一部の機能が使うことがあるので、削除はしない。

1. 同じ「認証情報」の一覧から「Browser key (auto created by Firebase)」を開く。
2. 「アプリケーションの制限」で「ウェブサイト」を選び、「項目を追加」で `https://<プロジェクトID>.firebaseapp.com/*` だけを登録する。
3. 「API の制限」で「キーを制限」を選び、Identity Toolkit API と Token Service API だけにチェックを入れる。
4. 「保存」を押す。

### リリース後にデバッグ用の SHA-1 を外す

デバッグ版を使わなくなったら、デバッグ用の SHA-1 を Android key と Firebase のフィンガープリントから外す。

## 6. Cloudflare Workers を用意する

リポジトリの `worker/` にある Worker `family-todo-workers`（設計書12章）を公開し、鍵を登録する。この章のコマンドは、すべて `worker/` フォルダで実行する。

### アカウントと `workers.dev` のサブドメイン

1. dash.cloudflare.com でメールアドレスとパスワードを入れてアカウントを作る。届いた確認メールのリンクを開く。カードの登録は要らない。
2. 左のメニューの「Workers & Pages」を開く。
3. 画面の下の方にある「Your subdomain」の「Change」を押し、サブドメイン（`<サブドメイン>.workers.dev` の部分）を好きな名前に変える。
   - 初期値は、アカウントのメールアドレスから自動で作られる。そのままだと、メールアドレスの一部が Worker の URL に出る
   - Worker の URL が変わるので、公開する前に変える。あとで変えたら、アプリの `familytodo.workerBaseUrl`（7章）も直し、ビルドし直して入れる
4. プランが「Free」のままであることを確かめる。「Workers Paid」への切り替えはしない。

### Worker を公開する

シークレットは公開済みの Worker に登録するので、先に公開する。

1. 必要なものを入れる。

   ```bash
   npm install
   ```

2. Cloudflare にログインする。ブラウザが開くので「許可」を押す。

   ```bash
   npx wrangler login
   ```

3. 公開する。プログラムを変えたときも、このコマンドで公開し直す。

   ```bash
   npm run deploy
   ```

4. 最後に出る `https://family-todo-workers.<サブドメイン>.workers.dev` のような URL を控える。
5. その URL をブラウザで開き、`{"error":"not_found"}` と出ることを確かめる。トップの URL には何も置いていないので、これが正しい表示。

### シークレットを登録する

| 名前 | 中身 | 渡し方 |
| --- | --- | --- |
| `FIREBASE_PROJECT_ID` | 2章で控えたプロジェクト ID | 入力欄に打つ |
| `GCP_SERVICE_ACCOUNT_JSON` | 5章でダウンロードした JSON ファイルの中身すべて | ファイルから渡す |
| `ALLOWED_EMAILS` | 家族の作成と招待コードの発行をしてよい Google アカウントのメールアドレス。複数ならカンマ区切り、すべて小文字 | 入力欄に打つ |

⚠️ **`GCP_SERVICE_ACCOUNT_JSON` は、入力欄に貼り付けず、必ずファイルから渡す。** 中身が欠けても登録は成功と表示され、アプリで家族を作るときに初めて失敗する。

1. プロジェクト ID を登録する。

   ```bash
   npx wrangler secret put FIREBASE_PROJECT_ID
   ```

2. サービスアカウントの鍵を登録する。ファイルの場所は実際のものに置き換える。

   ```bash
   npx wrangler secret put GCP_SERVICE_ACCOUNT_JSON < ~/Downloads/鍵ファイル名.json
   ```

   Windows の PowerShell では `<` が使えないので、次のように渡す。

   ```powershell
   Get-Content "$HOME\Downloads\鍵ファイル名.json" -Raw | npx wrangler secret put GCP_SERVICE_ACCOUNT_JSON
   ```

3. 家族の作成と招待コードの発行をしてよいメールアドレスを登録する。

   ```bash
   npx wrangler secret put ALLOWED_EMAILS
   ```

4. 3つの名前が出ることを確かめる。中身は表示されないので、正しく入ったかはここでは分からない。

   ```bash
   npx wrangler secret list
   ```

5. 鍵ファイルを PC から消し、ゴミ箱も空にする。あとで家族の作成に失敗したら、新しい鍵を作って登録し直す（8章「家族を作れない」）。

`wrangler secret put` を実行すると、その場で Worker の新しい版が公開される。`npm run deploy` をやり直す必要はない。

### 定期実行とログを確かめる

- 定期実行: 管理画面の「Workers & Pages」で Worker を選び、「Settings → Triggers → Cron Triggers」に `0 18 * * *`（日本時間の3時）が出ていれば登録できている。公開してから反映されるまで、最大で15分ほどかかる
- ログ: `npx wrangler tail` を動かしている間、公開中の Worker のログがその場で見られる

### プログラムを変えるときの注意

Workers の無料プランは、1回の呼び出しで使える CPU 時間が短い（10ミリ秒。通信の待ち時間は含まない）。署名の計算を毎回繰り返さないよう、アクセストークンと公開鍵は有効期限まで使い回す。

Cloudflare は、Wrangler に代わる `cf` という CLI を用意している（2026年11月に 1.0 の候補版）。移るまでは Wrangler を使い続けてよいとされているので、この手順書は Wrangler のままにする。

### 手元で動かす（必要なときだけ）

⚠️ **手元で動かしても、本番の Firestore を操作する。** データが入ってからは注意する。本番に触れずに試すには、`docs/development.md` の「ローカルでの動作確認」の方法を使う。

手元の Worker は、`wrangler secret put` で登録した値を使わず、`worker/.dev.vars` から読む。鍵を PC に残さない方針なので、試す間だけ別の鍵を作る。

1. 5章「サービスアカウントの鍵を作る」の手順で、別の鍵を作る。
2. `worker/.dev.vars.example` をコピーして `.dev.vars` を作り、次の3つを書く。
   - `FIREBASE_PROJECT_ID`
   - `GCP_SERVICE_ACCOUNT_JSON`（JSON を1行にまとめ、全体を `'` で囲む）
   - `ALLOWED_EMAILS`
3. Worker を起動し、そのままにする。

   ```bash
   npm run dev
   ```

4. 定期実行を試すときは、ブラウザで `http://localhost:8787/cdn-cgi/local/scheduled` を開く。手元では、時刻が来ても自動では動かない。
5. 試し終わったら、`.dev.vars` とダウンロードした鍵ファイルを消し、その鍵を「鍵」タブで削除する。

## 7. アプリへの引き渡し、動作確認、運用

### アプリの実装に渡すもの

| もの | 入れる場所 |
| --- | --- |
| `google-services.json`（3章） | リポジトリの `android/app/` フォルダ |
| Workers の URL（6章） | `android/local.properties` の `familytodo.workerBaseUrl` |
| 署名鍵の場所とパスワード（1章） | `android/keystore.properties` |

書き方は `docs/development.md` の「アプリのビルド」にある。どれもコミットしない。

### サーバー側だけで確かめること

多くは、読み取りだけのスクリプトで確かめられる。何も作らず、変えない。`✗` と `?` が出たところを、下のチェックリストの画面で見る。

⚠️ 結果にはプロジェクト ID、管理者のメールアドレス、Worker の URL が出るので、公開の場所に貼らない。鍵やトークンの中身は出ない。

1. Firebase と Google Cloud の設定を確かめる。Google Cloud コンソールから Cloud Shell を開き、リポジトリを取ってきて実行する。

   ```bash
   git clone https://github.com/yohhoy/family-todo
   ```

   ```bash
   bash family-todo/scripts/check_server_gcp.sh <プロジェクトID>
   ```

2. Worker を確かめる。`npx wrangler login`（6章）を済ませた PC で、リポジトリの一番上のフォルダから実行する。

   ```bash
   scripts/check_server_worker.sh https://family-todo-workers.<サブドメイン>.workers.dev
   ```

スクリプトでは確かめられないので、必ず画面で見るもの:

- 「認証済み」でのルール プレイグラウンド
- Worker の Cron Triggers
- Cloudflare のプラン
- オーナーと編集者に知らないアカウントがないか（一覧はスクリプトが出す）

チェックリスト:

Firebase コンソール:

- [ ] Authentication の Sign-in method で、有効なのが Google だけである
- [ ] Firestore の「ルール」タブの内容が、`firebase/firestore.rules` と同じである
- [ ] 「ルール」タブの「ルール プレイグラウンド」で、未認証のまま `families/test` を get すると拒否される
- [ ] 同じルール プレイグラウンドで「認証済み」をオンにし、適当な UID を入れて `families/test` を get しても拒否される（家族のメンバーでない人は読めない）
- [ ] Firestore の「インデックス」タブで `todos` の `(done, doneAt)` が有効である

Google Cloud コンソール:

- [ ] 「IAM」画面で、サービスアカウント `family-todo-workers` のロールが、5章の2つだけである
- [ ] 同じ「IAM」画面で、知らないアカウントに「オーナー」や「編集者」が付いていない
- [ ] Android key に、アプリの制限（パッケージ名と SHA-1）と API の制限（5つ）が付いている
- [ ] Browser key に、ウェブサイトの制限と API の制限（2つ）が付いている

Cloudflare:

- [ ] `npx wrangler secret list` に `FIREBASE_PROJECT_ID`、`GCP_SERVICE_ACCOUNT_JSON`、`ALLOWED_EMAILS` が出る
- [ ] Worker の Cron Triggers に `0 18 * * *` が出ている

料金:

- [ ] Firebase も Cloudflare も無料プランのままで、課金アカウントやカードが登録されていない

### リリース版を作り、実機に入れる

1. `android/keystore.properties` に、署名鍵の場所とパスワードを書く。`storePassword` と `keyPassword` には、同じキーストアのパスワードを書く（理由は1章）。
2. リポジトリの一番上のフォルダで、署名付きの APK を作る。必要な値が APK に残っているかも、あわせて調べる。

   ```bash
   scripts/check_release.sh
   ```

   APK は `android/app/build/outputs/apk/release/app-release.apk` にできる。名前が `app-release-unsigned.apk` なら署名されていないので、`keystore.properties` を見直す。

3. APK の署名が本番用の鍵のものかを確かめる。表示された SHA-1 と SHA-256 を、1章で控えた値と比べる（コロンの有無と大文字小文字の違いは無視してよい）。

   ```bash
   "$(ls -d ~/Library/Android/sdk/build-tools/* | sort -V | tail -1)/apksigner" verify --print-certs android/app/build/outputs/apk/release/app-release.apk
   ```

4. 端末にデバッグ版が入っていれば消す。署名が違うので、上書きでは入れられない。

   ⚠️ 端末内のデータが消える。まだサーバーに送っていない操作は元に戻せないので、先にオンラインで同期させる。

   ```bash
   ~/Library/Android/sdk/platform-tools/adb uninstall jp.yoh.android.familytodo
   ```

5. リリース版を入れる。

   ```bash
   ~/Library/Android/sdk/platform-tools/adb install android/app/build/outputs/apk/release/app-release.apk
   ```

次からの更新は、同じ鍵で署名した APK を `adb install -r` で上書きする。データは消えない。

### アプリと合わせて確かめること

`docs/test-plan.md` の「手動チェックリスト」を行う。`npx wrangler tail` を動かしておくと、アプリから Worker が呼ばれたことも見える。

- [ ] Cloudflare の Worker の画面で、CPU 時間が10ミリ秒に収まっている（設計書16章）

### 家族に配る前に、アプリを Google に登録する

Google の開発者確認に備える（設計書14章）。2026-12-22 時点の公式の予定は次のとおり。

- 2026-09-30: ブラジル、インドネシア、シンガポール、タイで、参加しているストアを対象に始まった
- 2027年1月から: 世界へ順に広げる。日本の開始日は公式に記載がない

登録の手順:

1. Android Developer Console で、小規模配布用（limited distribution）のアカウントを作る。
   - 無料で、公的な身分証は要らない
   - 2段階認証と、氏名と住所を入れた Google の支払いプロファイルが要る
2. パッケージ名 `jp.yoh.android.familytodo` を登録する。1章の鍵で署名した APK を出して、自分のアプリだと示す。
3. 家族の端末を登録する。QR コードかリンクを端末で開き、承認してもらう（50台まで）。

### 運用で行うこと

#### 作業のあとはログアウトする

設定や公開が終わったら、`worker/` で `npx wrangler logout`、`firebase/` で `npx firebase logout` を実行する。PC にログインが残っていると、PC を乗っ取られたときに Worker を書き換えられ、登録した鍵を抜き出されるおそれがある。

#### 家族の作成と招待コードの発行ができる人を変える

`npx wrangler secret put ALLOWED_EMAILS` で全体を入れ直す。参加するだけの家族は入れなくてよい（招待コードで参加する）。リストにない人は、家族のメンバーでも招待コードを発行できない。

#### メンバーを外す

設計書13章「メンバーの削除・脱退」の手順で行う。`uid` は Authentication の「ユーザー」タブでメールアドレスから調べられる。

#### 無料枠の消費を見る

見込みと上限は設計書16章。

- Firestore の「使用状況」タブ: 読み取り・書き込みの回数
- Cloudflare の Worker の画面: リクエスト数

#### サービスアカウントの鍵を差し替える

1. 漏れたおそれがあるときは、先に「鍵」タブで古い鍵を削除する。新しい鍵を登録するまで、Worker は動かなくなる。
2. 5章「サービスアカウントの鍵を作る」の手順で、新しい鍵を作る。
3. 6章「シークレットを登録する」の手順で、`GCP_SERVICE_ACCOUNT_JSON` を入れ直す。
4. アプリから Worker を使う操作（招待コードの発行など）ができることを確かめる。招待コードは、`ALLOWED_EMAILS` にあるアカウントで発行する。
5. 古い鍵が残っていれば「鍵」タブで削除する。

漏れたおそれがあるときは、鍵の削除だけでは足りないことがある（5章「サービスアカウントの鍵を作る」）。

## 8. うまくいかないとき

| 症状 | 見るところ |
| --- | --- |
| リリース版でだけサインインに失敗する | 「リリース版でサインインできない」 |
| 「新しく家族を作る」が `internal` で失敗する | 「家族を作れない」 |
| Logcat に `API_KEY_SERVICE_BLOCKED` や `are blocked` と出る | 「APIキーの制限で止まる」 |
| サービスアカウントの鍵を作れず、「組織のポリシーにより無効」と出る | 「鍵を作れない」 |
| ビルドが「SDK location not found」で止まる | `docs/development.md` の「うまく動かないとき」 |

### リリース版でサインインできない

Logcat に次のように出たら、本番用の鍵の SHA-1 が Firebase に登録されていない可能性が高い。

```
CredManProvService: GetCredentialResponse error returned from framework
```

1. 7章「リリース版を作り、実機に入れる」の3で、APK の署名の SHA-1 を調べる。
2. Firebase コンソールの「プロジェクトの設定 → 全般 → マイアプリ」のフィンガープリントに、同じ SHA-1 があるかを見る。
3. なければ、本番用の鍵の SHA-1 と SHA-256 を足す。
4. Android key の「アプリケーションの制限」（5章）にも、同じ SHA-1 があるかを見る。
5. `google-services.json` をダウンロードし直して `android/app/` に置き、APK を作り直して入れる。

### 家族を作れない

1. `worker/` で `npx wrangler tail` を動かしたまま、アプリでもう一度家族を作る。
2. ログの `unhandled error at /families/create:` の後ろに出る理由を、次の表で探す。

   | 理由 | 原因と対処 |
   | --- | --- |
   | `GCP_SERVICE_ACCOUNT_JSON …` | 登録した鍵の中身が欠けているか、別のファイル。鍵を差し替える |
   | `token endpoint returned 400 invalid_grant` など | Google が鍵を受け付けない。鍵を作ったばかりなら、1分ほど待ってからやり直す（使えるまで60秒以上かかることがある）。続くなら、鍵を差し替える |
   | `firestore 403 PERMISSION_DENIED` | サービスアカウントのロールが足りない。5章の2つが付いているかを見る |
   | `firestore 404 NOT_FOUND` | データベースがないか、`FIREBASE_PROJECT_ID` が違う。4章と6章を見る |

   鍵の差し替えは、7章「サービスアカウントの鍵を差し替える」の手順で行う。

ログに鍵やトークンの中身は出ない。

### APIキーの制限で止まる

1. Logcat のその行に書かれた API を、Android key の「API の制限」（5章）に足して保存する。
2. API の名前が読み取れなければ、公式の表で「すべての製品」に要るとされている Firebase Management API と Cloud Logging API を先に足してみる。
3. 数分待ってから試す。

### 鍵を作れない

会社などの組織が管理する Google アカウントで作業している可能性が高い。2024-05-03 以降に作られた組織では、サービスアカウントの鍵の作成が既定で禁止されている。個人の Google アカウントでプロジェクトを作り直す。

## 9. 根拠にした公式資料

2026-12-22 に確認。署名鍵と `.firebaserc` の2項目は 2026-12-19 に確認。

- 署名鍵（1章）: 推奨の鍵長は見つからない。[公式の例](https://developer.android.com/build/building-cmdline)は RSA 2048、[Google Play が作る鍵](https://support.google.com/googleplay/android-developer/answer/9842756)は 4096 なので、長いほうに合わせた
- `.firebaserc` と `google-services.json`: オープンソースでは、コミットしないことを勧めている（[CLI](https://firebase.google.com/docs/cli)、[設定ファイル](https://firebase.google.com/docs/projects/learn-more)）。プロジェクト ID は秘密の値ではないが、これに合わせてリポジトリに載せない
- テストユーザー（3章）: 名前、メールアドレス、プロフィールだけを使うなら、登録は要らない（[対象（Audience）の管理](https://support.google.com/cloud/answer/15549945)）
- データベースの作成（4章）: [Firestore を始める](https://firebase.google.com/docs/firestore/quickstart)
- FCM のロール（5章）: 非推奨のロールと、代わりのロール（[製品ごとのロール](https://firebase.google.com/docs/projects/iam/roles-predefined-product)）
- サービスアカウントの鍵（5章、8章）: 使えるまでの待ち時間、削除しても発行済みのアクセストークンは失効しないこと（[鍵の作成と削除](https://docs.cloud.google.com/iam/docs/keys-create-delete)）、組織での既定の禁止（[既定の制約](https://docs.cloud.google.com/resource-manager/docs/manage-baseline-constraints)）
- APIキー（5章）: 秘密ではないが、使う API だけに制限する（[チェックリスト](https://firebase.google.com/support/guides/security-checklist)）。必要な API の表（[APIキー](https://firebase.google.com/docs/projects/api-keys)）
- Workers（6章）: [サブドメイン](https://developers.cloudflare.com/workers/configuration/routing/workers-dev/)、[シークレットの登録](https://developers.cloudflare.com/workers/wrangler/commands/workers/)、[定期実行](https://developers.cloudflare.com/workers/configuration/cron-triggers/)、[CPU 時間の上限](https://developers.cloudflare.com/workers/platform/limits/)、[`cf` と Wrangler](https://developers.cloudflare.com/cf/wrangler/)
- APK の署名の確認（7章）: [apksigner](https://developer.android.com/tools/apksigner)
- アプリの登録（7章）: [開発者確認](https://developer.android.com/developer-verification)、[2027年の予定](https://developer.android.com/blog/posts/android-developer-verification-2027)、[小規模配布](https://developer.android.com/developer-verification/guides/limited-distribution)、[FAQ](https://developer.android.com/developer-verification/guides/faq)

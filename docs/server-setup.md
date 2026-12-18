# 家族共有TODOアプリ サーバー側セットアップ手順書

Dec 16, 2026 · @yohjp

## この手順書について

「家族共有TODOアプリ 設計書」（以下、設計書）の第2部に沿って、サーバー側をゼロから用意する手順をまとめる。サーバー側は Firebase（Sparkプラン）と Cloudflare Workers（無料プラン）だけで構成し、どちらもカード登録をしない（設計書10章）。設計書は Cloud Functions を使わず、通知送信・家族参加・カテゴリ削除・定期の物理削除を Workers で行う。

設計書に書かれていない値や構成は、この手順書で決めた。設計に関わるものは設計書にも載せている。Workers のコード（各エンドポイントの中身）とアプリの実装はこの手順書の範囲外で、ここでは動かすための土台と設定値を用意する。

設定ファイルと Workers のコードは、1つの Git リポジトリにまとめてある。

- `android/`: アプリとウィジェット
- `worker/`: Worker `family-todo-workers`
- `firebase/`: Firestore のルールとインデックス
- `docs/`: 設計書とこの手順書

`google-services.json`、署名鍵、サービスアカウントの鍵はリポジトリに入れない（`.gitignore` で除外済み）。

### 用意するもの

| 項目 | 作るもの・使うもの | 設計書 |
| --- | --- | --- |
| Firebase プロジェクト | Sparkプランのまま使う。課金アカウントは紐付けない | 10章 |
| Authentication | Google サインインだけを有効にする | 10章、14章 |
| Cloud Firestore | データベース、セキュリティルール、複合インデックス `(done, doneAt)` | 13章、14章 |
| Cloud Messaging (FCM) | HTTP v1 API。トピック `family_{familyId}` へ送る | 11章 |
| サービスアカウント | Workers が Firestore と FCM を操作するための鍵。権限は2つだけ | 12章 |
| APIキーの制限 | Android key をこのアプリと必要な5つの API に限定し、Browser key も最小限に制限 | 14章 |
| Cloudflare Workers | `/notify`、`/families/create`、`/join`、`/invite`、`/categories/delete` と、1日1回の Cron Trigger | 12章 |
| 署名鍵 | APK の署名と、Firebase・APIキーへの SHA-1 登録に使う | 14章 |

### 前提

- 管理者が使う Google アカウント（Firebase の所有者になる。家族を作る人と同じでもよい）
- Cloudflare アカウント（無料。カード登録不要）
- 2段階認証: 管理者の Google アカウントと Cloudflare アカウントの両方で有効にしておく。どちらかを乗っ取られると、データベースや Worker を丸ごと操作されてしまうため
  - Google: 「Google アカウント → セキュリティ → 2段階認証プロセス」
  - Cloudflare: 管理画面右上の「My Profile → Authentication → Two-Factor Authentication」
- 作業用のPC: Node.js の LTS 版、JDK（`keytool` を使う）、ブラウザ
- 作業の順番: 署名鍵 → Firebase → Authentication → Firestore → FCM・サービスアカウント・APIキー → Workers → 動作確認
  - 署名鍵の SHA-1 を Firebase とAPIキーの両方に登録するため、署名鍵を最初に作る

## 0. 始める前に: 用語とツールの準備

Firebase も Cloudflare も初めて使う前提で、手順に出てくる言葉と、作業用PCに入れるものを先にまとめる。各章の手順は、この章の準備が済んでいる前提で書いている。

### 出てくる言葉

| 言葉 | 意味 |
| --- | --- |
| Firebase | Google のアプリ向けサービス群。この手順では認証・データベース・通知の3つを使う。管理画面は「Firebase コンソール」 |
| Google Cloud | Firebase の土台になっている Google のクラウド。Firebase のプロジェクトは同じ名前で Google Cloud にも現れ、サービスアカウントや APIキーはこちらの画面（Google Cloud コンソール）で設定する |
| プロジェクト | Firebase でアプリ1つ分の設定とデータをまとめる単位。この手順で1つ作る |
| Spark プラン | Firebase の無料プラン。上限を超えると止まるだけで、請求は来ない。Blaze プラン（従量課金）はカード登録が要るので使わない |
| Authentication | Firebase のサインイン機能。ここでは Google アカウントでのサインインだけを使う |
| Cloud Firestore | Firebase のデータベース。TODO やカテゴリを保存する。データは「コレクション」（フォルダのようなもの）と「ドキュメント」（1件分のデータ）で構成される |
| セキュリティルール | Firestore に「誰が何を読み書きできるか」を決めるルール。設計書14章のコードをそのまま入れる |
| インデックス | Firestore で条件付きの検索を速くするための索引。条件の組み合わせによっては自分で作る必要がある |
| FCM（Firebase Cloud Messaging） | 端末へプッシュ通知を送る仕組み。ここでは「更新あり」の合図を送るだけに使う |
| Cloudflare Workers | Cloudflare のサーバー機能。自分でサーバーを用意せずにプログラムを公開できる。家族の作成・参加や通知の送信をここで行う |
| Cron Triggers | Workers のプログラムを決まった時刻に自動で動かす機能。1日1回の物理削除に使う |
| サービスアカウント | 人ではなくプログラム用の Google のアカウント。Workers が Firestore と FCM を操作するときに使う。「鍵」（JSONファイル）を持った人は誰でもこのアカウントとして操作できるので、厳重に扱う |
| APIキー | アプリが Firebase に接続するときに使う識別用の文字列。`google-services.json` に入っている。秘密の値ではないが、悪用を防ぐため使えるアプリを制限する |
| 署名鍵と SHA-1 | APK に付ける電子署名の鍵と、その鍵の指紋（SHA-1、SHA-256）。指紋を Firebase に登録すると、自分のアプリからだけGoogleサインインできるようになる |
| `google-services.json` | Firebase に Android アプリを登録すると受け取る設定ファイル。アプリのソースに入れる |
| ターミナル | コマンドを打ち込む画面。Windows は「ターミナル」または「PowerShell」、Mac は「ターミナル」アプリ。この手順で `コマンド` と書いたものはここに打ち込んで Enter を押す |

### 作業用PCに入れるもの

1. **Android Studio**: アプリを作るのに使う。同梱の JDK に、1章で使う `keytool` が入っている。
   - Windows の場所: `C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe`
   - Mac の場所: `/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool`
   - ターミナルで `keytool` と打って「コマンドが見つからない」と出たら、上の場所をフルパスで指定するか、その bin フォルダを PATH に足す。
2. **Node.js（LTS 版）**: nodejs.org から LTS と書かれた方を入れる。Firebase CLI と Cloudflare の Wrangler を動かすのに使う。入れたらターミナルで次を打ち、バージョン番号が表示されれば準備できている。

```
node -v
npm -v
```

Windows の PowerShell で `npx` や `firebase` を打ったときに「このシステムではスクリプトの実行が無効になっている」というエラーが出たら、`npx.cmd`、`firebase.cmd` のように後ろに `.cmd` を付けて打つ。この手順書のコマンドも同じように読み替える。

3. **ブラウザ**: Firebase コンソールと Cloudflare の管理画面を使う。管理者の Google アカウントでサインインしておく。

### 作業中に控える値

途中で出てくる値を、あとの章とアプリの実装で使う。メモ帳などに控えながら進める。パスワードと鍵ファイルは、このメモとは別にパスワードマネージャーなどへ保管する。

| 値 | 出てくる章 | 使う場所 |
| --- | --- | --- |
| パッケージ名 | 1章 | Firebase の登録、APIキーの制限 |
| 署名鍵の SHA-1 と SHA-256 | 1章 | Firebase の登録、APIキーの制限 |
| プロジェクト ID | 2章 | Firebase CLI、Workers の設定 |
| ウェブクライアント ID | 3章 | アプリのGoogleサインイン |
| サービスアカウントの鍵（JSON） | 5章 | Workers のシークレット（登録したらPCから消す） |
| Workers の URL | 6章 | アプリから `/notify` などを呼ぶ |

## 1. 署名鍵を作り SHA-1 を控える

APK は署名鍵で署名して家族の端末へ直接入れ、Googleサインインのため Firebase にもこの鍵の SHA-1 を登録する（設計書14章「配布と無料枠の消費対策」）。鍵をなくすと上書き更新ができなくなるので、最初に作って安全に保管する。

1. 署名鍵（キーストア）を作る。ファイル名は `family-todo-release.jks`、別名（alias）は `release` とする。

```
keytool -genkeypair -v -keystore family-todo-release.jks -alias release -keyalg RSA -keysize 2048 -validity 10000
```

実行すると、次の順に聞かれる。

- キーストアのパスワード（2回）: 打っても画面には表示されない
  - パスワードマネージャーで作った20文字以上のランダムな文字列にする（最低は6文字だが、短いとキーストアが漏れたときに破られやすい）
  - 忘れると鍵が使えなくなるので、すぐにパスワードマネージャーに控える
- 姓名、組織単位、組織名、市区町村、都道府県、国コード: 家族内で使うだけなので、名前だけ入れて残りは空欄のまま Enter でよい。国コードは `JP`
- 最後に「正しいですか」と聞かれたら `yes`（または「はい」）と打つ

コマンドを実行したフォルダに `family-todo-release.jks` ができれば成功。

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

4. キーストアとパスワードは、リポジトリに入れず、パスワードマネージャーなど別の場所にも複製を置く。

アプリのパッケージ名（`applicationId`）も、この後の Firebase 登録と API キー制限で使う。値は `jp.yoh.android.familytodo` とする。パッケージ名は後から変えると Firebase の再登録が要り、配布後は変えられない。

## 2. Firebase プロジェクトを作り Android アプリを登録する

プロジェクトは Spark プラン（無料）のまま使い、Blaze へのアップグレードや課金アカウントの紐付けはしない（設計書10章）。

### プロジェクトの作成

1. Firebase コンソール（console.firebase.google.com）を管理者の Google アカウントで開き、「プロジェクトを作成」を選ぶ。
2. プロジェクト名を入れる。名前は `family-todo` とする。表示されたプロジェクト ID（例: `family-todo-xxxxx`）を控える。Workers の設定で使う。
3. Google アナリティクスは使わないので、無効にする。
4. 作成後、左下のプランが「Spark」になっていることを確かめる。

途中で出る画面への対応:

- 初めて Firebase コンソールを開くと、利用規約への同意を求める画面が出る。内容をご自身で確かめて進める
- 作成の途中で Gemini in Firebase などの追加機能を有効にするか聞かれたら、このアプリでは使わないので無効のままにする
- 「アップグレード」や「Blaze」と書かれたボタンは、この手順では一度も押さない

### Android アプリの登録

1. プロジェクトの概要で Android のアイコンを選ぶ。
2. パッケージ名に 1章で決めた値（`jp.yoh.android.familytodo`）を入れる。アプリのニックネームは任意。
3. デバッグ用の署名証明書 SHA-1 の欄に、署名鍵の SHA-1 を入れて登録する。
4. `google-services.json` をダウンロードする。リポジトリの `android/app/` フォルダに置くファイルで、APIキーやプロジェクト ID が入っている。
5. 「プロジェクトの設定 → 全般 → マイアプリ」で、このアプリに「フィンガープリントを追加」から次を足す。
   - 署名鍵の SHA-256
   - 開発中はデバッグ用の鍵の SHA-1
6. フィンガープリントを足したら `google-services.json` をダウンロードし直す（Googleサインイン用の OAuth クライアントが追記されるため）。

補足:

- 手順3の SHA-1 の欄は「デバッグ用の署名証明書 SHA-1（省略可）」という名前だが、ここには署名鍵（本番用）の SHA-1 を入れる。Googleサインインに必要なので、省略しない
- その後の「Firebase SDK の追加」の説明はアプリ側の作業なので、ここでは読むだけで「次へ」で進めてよい
- `google-services.json` は、あとからでも「プロジェクトの設定（左上の歯車アイコン）→ 全般 → マイアプリ」から何度でもダウンロードできる

## 3. Authentication で Google サインインだけを有効にする

サインイン方法は Google だけにし、匿名やメールとパスワードなどはすべて無効にする（設計書10章、14章「Google以外のサインインを無効にする」）。許可リストのメールアドレスを、別のサインイン方法で他人に使われないようにするため。

1. Firebase コンソールの「Authentication」で「始める」を選ぶ。
2. 「Sign-in method」で「Google」を選び、有効にする。プロジェクトのサポートメールには管理者のアドレスを選んで保存する。
3. 同じ画面で、Google 以外のプロバイダ（メール／パスワード、電話番号、匿名など）がすべて「無効」になっていることを確かめる。
4. Google の設定画面にある「ウェブ SDK 構成」のウェブクライアント ID を控える。Android のGoogleサインイン（Credential Manager など）でアプリに渡す値で、`google-services.json` にも入っている。
5. Google を有効にしたら、`google-services.json` をもう一度ダウンロードし、2章でダウンロードしたものと置き換える。
   - 場所は Firebase コンソールの「プロジェクトの設定 → 全般 → マイアプリ」
   - ウェブクライアント ID は、Google を有効にしたあとのファイルにだけ入る
6. 「設定 → ユーザーアカウントのリンク」は既定の「同じメールアドレスのアカウントを1つにまとめる」のままにする。Google だけでサインインするので、この設定は影響しない。
7. Google Cloud コンソールの「Google Auth Platform → 対象」（OAuth 同意画面）で、公開ステータスを確かめる。
   - 「テスト中」なら、家族全員のアドレスをテストユーザーに足すか、「本番環境」に切り替える
   - 使うのはメールアドレスと基本プロフィールだけなので、本番環境にしても Google の審査は要らない

Google Cloud コンソール（console.cloud.google.com）の開き方（以降の章でも同じ）:

- Firebase と同じ Google アカウントで開き、画面上部のプロジェクト選択で 2章のプロジェクトを選ぶ
- 左上の検索欄に画面名（「Google Auth Platform」など）を入れるとたどり着きやすい
- 「課金を有効にする」「無料トライアルを開始」などの案内が出ても、この手順では使わないので閉じてよい

Workers の `/families/create` は、IDトークンの `sign_in_provider` が `google.com` で `email_verified` が `true` のときだけ許可リストと照合する（設計書12章）。Authentication 側で追加の設定は要らない。

## 4. Firestore を作り、ルールとインデックスを入れる

データベースはコンソールで作り、セキュリティルールとインデックスは Firebase CLI でファイルから入れる。ファイルで管理しておくと、設計書との差分を確かめやすく、更新も同じコマンドで済む。

### データベースの作成

1. Firebase コンソールの「Firestore Database」で「データベースを作成」を選ぶ。
2. エディションを選ぶ画面が出たら Standard を選ぶ。データベース ID は `(default)` のままにする。
3. ロケーションは `asia-northeast1`（東京）を選ぶ。後から変えられない。
4. 「本番環境モードで開始」（すべての読み書きを拒否）を選んで作成する。テストモードは誰でも書き込めるので使わない。

コレクション（`users`、`families`、`invites`）は手で作らない。最初の家族は Workers の `/families/create` が作り、そのとき「未分類」カテゴリと `users/{uid}` も書かれる（設計書12章、13章）。

### CLI の準備

リポジトリの `firebase/` フォルダで次を実行する。

```
npm install -g firebase-tools
firebase login
firebase use --add
```

各行の意味と、実行したときに起きること:

- ターミナルで `cd （リポジトリの場所）/firebase` と打ってその中に移ってから始める
- `npm install -g firebase-tools`: Firebase をターミナルから操作するツール（Firebase CLI）を入れる
  - PC に1回だけでよい
  - Mac で権限のエラーが出たら、先頭に `sudo` を付けてやり直す
- `firebase login`: ブラウザが開くので、管理者の Google アカウントを選んで許可する
  - 「Gemini を使うか」「利用状況を送るか」と聞かれたら、どちらも n（いいえ）にする
- `firebase use --add`: このフォルダをどのプロジェクトに結び付けるかを決める。矢印キーで 2章で作ったプロジェクトを選び、別名（alias）を聞かれたら `default` と打つ

次の3つのファイルは、リポジトリの `firebase/` にすでに入っている。内容を変えるときは、テキストエディタで文字コードを UTF-8 のまま保存する。

### ファイルの中身

`firebase.json`:

```json
{
  "firestore": {
    "rules": "firestore.rules",
    "indexes": "firestore.indexes.json"
  }
}
```

`firestore.rules`: 設計書「14. セキュリティルール」のコードと同じ内容にする（設計書を変えたら、このファイルも合わせる）。この手順書には写しを置かない。設計書が変わったときに食い違うのを防ぐため。

`firestore.indexes.json`: 設計書13章の複合インデックス `(done, doneAt)` だけを入れる。履歴画面の「`done == true` を `doneAt` の新しい順」に合わせ、`doneAt` は降順にする。

```json
{
  "indexes": [
    {
      "collectionGroup": "todos",
      "queryScope": "COLLECTION",
      "fields": [
        { "fieldPath": "done", "order": "ASCENDING" },
        { "fieldPath": "doneAt", "order": "DESCENDING" }
      ]
    }
  ],
  "fieldOverrides": []
}
```

クエリとの関係:

- 初回取得の「`done == true` かつ `doneAt` が今日0時以降」もこのインデックスで足りるよう、アプリ側のクエリで `doneAt` の降順を指定する
- それでも実行時に「インデックスが必要」というエラーが出たら、その内容を `firestore.indexes.json` に足して入れ直す
- `updatedAt` での差分取得と `categoryId` での絞り込みは、自動で作られる単一フィールドのインデックスで足りる

### 反映する

```
firebase deploy --only firestore
```

反映後、コンソールの「ルール」タブで内容が入っていること、「インデックス」タブで `todos` の `(done, doneAt)` が「有効」になることを確かめる。インデックスは作成中の表示が数分続くことがある。

## 5. FCM・サービスアカウント・APIキーを設定する

Workers が FCM で通知を送り Firestore を操作できるようにし、アプリの APIキーをこのアプリ専用に絞る。

### FCM（HTTP v1 API）が使えるか確かめる

1. Firebase コンソールの「プロジェクトの設定 → Cloud Messaging」タブを開く。
2. 「Firebase Cloud Messaging API（V1）」が「有効」になっていることを確かめる。新しいプロジェクトでは最初から有効になっている。無効なら、その行のメニューから Google Cloud の画面を開き「有効にする」を押す。

設計書は HTTP v1 API を使う（設計書11章）。古い「レガシー API」や「サーバーキー」は使わない。通知の送り先はトピック `family_{familyId}` で、端末の登録はアプリ側が行うため、サーバー側でトピックを作る作業はない。

### Workers 用のサービスアカウントを作る

設計書12章のとおり、FCM 送信と Firestore 操作に同じサービスアカウントを使い、権限は2つだけにする。Firebase が最初から作る `firebase-adminsdk-…` というサービスアカウントは権限が広いので、Workers には使わない。

1. Google Cloud コンソールで「IAM と管理 → サービスアカウント」を開き、「サービスアカウントを作成」を押す。
2. 名前に `family-todo-workers` と入れる。ID は自動で入る。「作成して続行」を押す。
3. 「ロールを選択」で次の2つを追加する（検索欄に名前を入れると出る）。他のロールは付けない。
   - Cloud Datastore ユーザー（`roles/datastore.user`。Firestore の読み書き）
   - Firebase Cloud Messaging API 管理者（`roles/firebasecloudmessaging.admin`。通知の送信）
4. 次の「プリンシパルへのアクセス」は何も入れず「完了」を押す。
5. 一覧から `family-todo-workers` を開き、「鍵」タブ →「鍵を追加」→「新しい鍵を作成」→ JSON を選んで「作成」を押す。JSON ファイルが1つダウンロードされる。

この JSON ファイルが「鍵」で、持っている人は誰でもデータベース全体を操作できる。次の点を守る（設計書12章）。

- メールやチャットで送らない。コードのフォルダやリポジトリに入れない
- 6章で Workers のシークレットに登録したら、PC のダウンロードフォルダから消し、ゴミ箱も空にする
- 予備は持たない。なくしたら、同じ画面で新しい鍵を作って登録し直せばよい
- 漏れたおそれがあるときは、「鍵」タブでその鍵を削除し、新しい鍵を作って Workers に登録し直す

鍵の作成で「組織のポリシーにより無効」というエラーが出たら、会社などの管理下にある Google アカウントで作業している可能性が高い。個人の Google アカウントでプロジェクトを作り直す。

### APIキーをこのアプリに限定する

設計書14章「APIキーをこのアプリに限定する」の設定。家族以外の人が APIキーを持ち出して無料枠を使うのを防ぐ。

1. Google Cloud コンソールで「API とサービス → 認証情報」を開く。
2. APIキーの一覧にある「Android key (auto created by Firebase)」を開く。`google-services.json` の `current_key` と同じ値かを確かめる。
3. 「アプリケーションの制限」で「Android アプリ」を選び、「項目を追加」で次を登録する。
   - パッケージ名（`jp.yoh.android.familytodo`）と署名鍵の SHA-1
   - 開発中は、同じパッケージ名とデバッグ用の鍵の SHA-1 も
4. 「API の制限」で「キーを制限」を選び、次の5つだけにチェックを入れる。すでに一覧が入っていても、この5つ以外は外す。
   - Identity Toolkit API: サインイン
   - Token Service API: サインインしたままにするためのトークン更新
   - Cloud Firestore API: TODO の読み書き
   - Firebase Installations API: 通知の登録に使う端末ごとの ID
   - FCM Registration API: 通知を受け取るための登録
5. 「保存」を押す。反映まで数分かかることがある。
6. 7章の動作確認で、サインイン、TODO の追加、通知が届くことを確かめる。
   - どれかが失敗したら、Android Studio の Logcat に「`API_KEY_SERVICE_BLOCKED`」や「`are blocked`」という文字が出ていないかを見る
   - 出ていれば、その行に書かれた API を 4 の一覧に足して保存する

4 の5つは、どれもアプリ（Firebase の SDK）が使う API。Workers は APIキーを使わないので含めない。

#### Browser key の制限

同じ一覧に「Browser key (auto created by Firebase)」がある場合、このアプリは Android 版だけなので使わない。ただし削除はせず、使える範囲を最小にしておく。

- 制限する理由: 制限のないキーを残すと、漏れたときに誰でも使えてしまう
- 削除しない理由: Firebase の一部の機能がこのキーを使うことがあり、制限だけで十分に守れる

1. 「Browser key (auto created by Firebase)」を開く。
2. 「アプリケーションの制限」で「ウェブサイト」を選び、「項目を追加」で `https://プロジェクトID.firebaseapp.com/*` だけを登録する。プロジェクト ID は 2章で控えた値（`family-todo` の後ろに数字が付いていることがある）。
3. 「API の制限」で「キーを制限」を選び、Identity Toolkit API と Token Service API だけにチェックを入れて「保存」を押す。

#### リリース後

デバッグ版を使わなくなったら、デバッグ用の SHA-1 を APIキーと Firebase のフィンガープリントから外す。

## 6. Cloudflare Workers を用意する

Workers には、家族の作成・参加、招待コード、カテゴリ削除、通知の送信、1日1回の物理削除を置く（設計書12章）。この章では、アカウントとプロジェクトを作り、設定値と鍵を登録して、公開できるところまでを行う。各エンドポイントのプログラムは別途書く。

### アカウントと `workers.dev` のサブドメイン

1. dash.cloudflare.com でメールアドレスとパスワードを入れてアカウントを作る。届いた確認メールのリンクを開く。カードの登録は要らない。利用規約への同意はご自身で内容を確かめて進める。
2. 左のメニューの「Workers & Pages」を開く。初回は `workers.dev` のサブドメイン（URL の一部になる名前。例: `yourname.workers.dev`）を決めるよう求められるので、好きな名前を入れる。
3. プランが「Free」のままであることを確かめる。「Workers Paid」への切り替えはしない。

### プロジェクトを作る

Worker のプロジェクトは、リポジトリの `worker/` にすでに入っている（`package.json`、`wrangler.jsonc`、`src/index.ts`）。Worker の名前 `family-todo-workers` は、公開後の URL になる。

ターミナルで `worker/` に移り、必要なものを入れてから Cloudflare にサインインする。`npx wrangler login` ではブラウザが開くので「許可」を押す。

```
cd （リポジトリの場所）/worker
npm install
npx wrangler login
```

`npm install` で `workerd` のインストールスクリプトを止めたという警告が出たら、`npm install-scripts approve workerd` で許可する。手元で `npx wrangler dev` を動かすのに使う。

### 設定ファイルを確かめる

`worker/wrangler.jsonc` には、次の設定がすでに入っている。`FIREBASE_PROJECT_ID` の値だけを、2章で控えたプロジェクト ID に置き換える。

```
{
  "name": "family-todo-workers",
  "main": "src/index.ts",
  "compatibility_date": "2026-12-01",
  "vars": {
    "FIREBASE_PROJECT_ID": "family-todo-xxxxx"
  },
  "triggers": {
    "crons": ["0 18 * * *"]
  }
}
```

- `vars` の `FIREBASE_PROJECT_ID`: 2章で控えたプロジェクト ID に置き換える。IDトークンの検証と Firestore・FCM の宛先に使う。秘密の値ではないので `vars` に書く
- `triggers` の `crons`: 設計書12章の「1日1回の物理削除」。時刻は UTC で書くので、`0 18 * * *` は日本時間の毎朝3時。家族が使わない時間帯にしている

### 一度公開してから鍵を登録する

シークレット（秘密の設定値）は公開済みの Worker に登録するので、先にリポジトリの雛形のまま公開する。

```
npx wrangler deploy
```

最後に `https://family-todo-workers.（サブドメイン）.workers.dev` のような URL が出る。ブラウザで開いて `{"error":"not_found"}` と出れば公開できている。雛形はトップの URL に何も置いていないため、この表示になる。この URL を控える。

次に、設計書12章・14章のシークレットを登録する。

| 名前 | 中身 |
| --- | --- |
| `GCP_SERVICE_ACCOUNT_JSON` | 5章でダウンロードしたサービスアカウントの JSON ファイルの中身すべて |
| `ALLOWED_EMAILS` | 家族を作ってよい Google アカウントのメールアドレス。複数ならカンマ区切り、すべて小文字 |

Mac では、ファイルの場所を実際のものに置き換えて次を実行する。

```
npx wrangler secret put GCP_SERVICE_ACCOUNT_JSON < ~/Downloads/鍵ファイル名.json
npx wrangler secret put ALLOWED_EMAILS
```

Windows の PowerShell では `<` が使えないので、次のように渡す。

```
Get-Content "$HOME\Downloads\鍵ファイル名.json" -Raw | npx wrangler secret put GCP_SERVICE_ACCOUNT_JSON
npx wrangler secret put ALLOWED_EMAILS
```

`ALLOWED_EMAILS` は入力を促されるので、アドレスを打って Enter を押す。

登録できたかは次で確かめる（名前だけが表示され、中身は表示されない）。

```
npx wrangler secret list
```

確かめたら、鍵ファイルを PC から消し、ゴミ箱も空にする（ゴミ箱に残っていると、消したことにならない）。

### プログラムを書いて公開する

`src/index.ts` （雛形には入口だけがあり、いまは 501 を返す）に、設計書12章のエンドポイントと定期実行の中身を書き、もう一度 `npx wrangler deploy` で公開する。書くものの一覧:

| 入口 | 役割 |
| --- | --- |
| POST `/families/create` | 許可リストの人だけが家族を作る。未分類カテゴリと users も同じトランザクションで書く |
| POST `/invite` | 招待コード（英数字10桁、24時間、1回限り）を発行する |
| POST `/join` | 招待コードで家族に加わる |
| POST `/notify` | 家族のトピックへ「更新あり」を高優先度で送る |
| POST `/categories/delete` | 移動先を指定してカテゴリを削除する |
| 定期実行（`scheduled`） | 削除から30日を過ぎた TODO を物理削除する |

プログラムを書くときに使う接続先（xxxxx はプロジェクト ID）:

- IDトークンの検証
  - 公開鍵: `https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com`
  - 発行元（`iss`）: `https://securetoken.google.com/xxxxx`
  - 対象（`aud`）: プロジェクト ID
- サービスアカウントのアクセストークン: `https://oauth2.googleapis.com/token` で取得
  - スコープ: `https://www.googleapis.com/auth/datastore` と `https://www.googleapis.com/auth/firebase.messaging`
- Firestore: `https://firestore.googleapis.com/v1/projects/xxxxx/databases/(default)/documents`
- FCM: `https://fcm.googleapis.com/v1/projects/xxxxx/messages:send`

プログラムを書くときの注意:

- Workers の無料プランは、1回の呼び出しで使える CPU 時間が短い（10ミリ秒程度。通信の待ち時間は含まない）。署名の計算を毎回繰り返さないよう、アクセストークンと公開鍵は有効期限まで使い回すように書く
- 設計書12章のとおり、ログに IDトークン、招待コード、TODO やカテゴリの中身を出さない

物理削除の探し方（設計書12章）:

- families を順に読み、各家族の `todos` を「`deletedAt` が30日より前」だけで探す。自動の単一フィールドのインデックスで足りる
- 条件「`deleted == true` かつ `deletedAt` から30日を過ぎた」をそのままクエリにしないのは、複合インデックス (deleted, `deletedAt`) が要るため。`deletedAt` は削除の印と同時にしか書けないルールなので、`deletedAt` だけで絞れる
- 削除の直前に `deleted == true` も確かめる

### 動きを見る

公開中のログは `npx wrangler tail` でその場で見られる。定期実行は、管理画面の Worker の「設定 → トリガー」に `0 18 * * *` が出ていれば登録できている。

#### 手元で動かすときのシークレット

手元の `npx wrangler dev` は、`wrangler secret put` で登録した値を使わず、`worker/` フォルダの `.dev.vars` というファイルから読む。鍵を PC に残さない方針なので、手元で試す間だけ別の鍵を作る。

1. 5章の手順で別の鍵を作る。
2. `worker/.dev.vars.example` をコピーして `.dev.vars` を作り、次の2つを書く。
   - `GCP_SERVICE_ACCOUNT_JSON`（JSON を1行にまとめ、全体を `'` で囲む）
   - `ALLOWED_EMAILS`
3. 試し終わったら `.dev.vars` を消し、その鍵を「鍵」タブで削除する。

`.dev.vars` はリポジトリの `.gitignore` で除外してあり、コミットされない。

#### 定期実行を手元で試す

1. `npx wrangler dev --test-scheduled` を実行したままにする。
2. ブラウザで `http://localhost:8787/cdn-cgi/local/scheduled` を開く（Wrangler の版によっては `/cdn-cgi/handler/scheduled` や `/__scheduled`）。

手元でも本番の Firestore を操作するので、データが入ってからは注意する。

## 7. アプリへの引き渡し、動作確認、運用

### アプリの実装に渡すもの

| もの | 入れる場所 |
| --- | --- |
| `google-services.json`（3章で最後にダウンロードしたもの） | リポジトリの `android/app/` フォルダ |
| ウェブクライアント ID（3章） | Googleサインインの設定 |
| Workers の URL（6章） | `/notify`、`/families/create` などを呼ぶときの宛先 |
| 署名鍵（1章） | リリース用 APK の署名 |

### サーバー側だけで確かめること

- [ ] Authentication の Sign-in method で、有効なのが Google だけである
- [ ] Firestore の「ルール」タブの内容が、設計書14章のコードと同じである
- [ ] 「ルール」タブの「ルール プレイグラウンド」で、未認証のまま `families/test` を get すると拒否される
- [ ] 同じルール プレイグラウンドで「認証済み」をオンにし、適当な UID を入れて `families/test` を get しても拒否される（家族のメンバーでない人は読めない）
- [ ] Firestore の「インデックス」タブで `todos` の `(done, doneAt)` が有効である
- [ ] サービスアカウント `family-todo-workers` のロールが2つだけである（Google Cloud の「IAM」画面で確かめる）
- [ ] 同じ「IAM」画面で、知らないアカウントに「オーナー」や「編集者」が付いていない
- [ ] Android key にアプリの制限（パッケージ名と SHA-1）と API の制限（5つ）が付き、Browser key も制限されている
- [ ] `npx wrangler secret list` に `GCP_SERVICE_ACCOUNT_JSON` と `ALLOWED_EMAILS` が出る
- [ ] Worker のトリガーに `0 18 * * *` が出ている
- [ ] Firebase も Cloudflare も無料プランのままで、課金アカウントやカードが登録されていない

### アプリができてから確かめること

- [ ] 許可リストのアカウントでサインインして家族を作ると、Firestore に families、その下の「未分類」カテゴリ、users ができる
- [ ] 許可リストにないアカウントでは、サインインはできても家族を作れない
- [ ] 招待コードで別の端末から参加でき、同じコードは2回目に拒否される
- [ ] 片方の端末で TODO を足すと、もう片方の一覧とウィジェットに届く（`wrangler tail` で `/notify` が呼ばれたことも見える）
- [ ] カテゴリを削除すると、中の TODO が移動先に移る
- [ ] 削除した TODO に `deleted` と `deletedAt` が入り、定期実行を手元で試すと30日を過ぎたものだけが消える

### 運用で行うこと

- **作業のあとはログアウトする**: 設定や公開が終わったら `npx wrangler logout` と `firebase logout` を実行する
  - PC にログインが残っていると、PC を乗っ取られたときに Worker を書き換えられ、登録した鍵を抜き出されるおそれがある
  - 次に作業するときは `npx wrangler login` と `firebase login` でログインし直す
- **家族を作れる人を変える**: `npx wrangler secret put ALLOWED_EMAILS` で全体を入れ直す
  - 入れた内容で上書きされる
  - 参加するだけの家族は許可リストに入れなくてよい（招待コードで参加する）
- **メンバーを外す**（設計書13章）: Firebase コンソールの Firestore で次のものを消す。`uid` は Authentication の「ユーザー」タブでメールアドレスから調べられる
  - `families/{familyId}` の `memberUids` から、その人の `uid`
  - 同じドキュメントの `memberNames` から、その人の項目
  - `users/{uid}` の `familyId`
- **無料枠の消費を見る**: 設計書16章の見込みは読み取り1日約4千回、上限は5万回
  - Firestore の「使用状況」タブ: 読み取り・書き込みの回数
  - Cloudflare の Worker の画面: リクエスト数
- **サービスアカウントの鍵を差し替える**: 5章の手順で新しい鍵を作り、6章の手順で `GCP_SERVICE_ACCOUNT_JSON` を入れ直してから、古い鍵を削除する
- **署名鍵を守る**: キーストアとパスワードは2か所以上に保管する。なくすと家族の端末へ上書き更新できなくなる

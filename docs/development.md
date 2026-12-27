# 開発の手順

手元での開発、ビルドと反映、動作確認、テストの手順をまとめる。要件とテストの対応表は `docs/test-plan.md` を見る。

## フォルダ構成

| フォルダ | 中身 |
| --- | --- |
| `android/` | Android アプリ本体とウィジェット。Android Studio ではこのフォルダを開く |
| `worker/` | Cloudflare Worker `family-todo-workers`（`package.json` と `wrangler.jsonc`） |
| `firebase/` | Firestore のセキュリティルールとインデックス（Firebase CLI で反映） |
| `scripts/` | テスト、スクリーンショット、動作確認用のデータ、本番の設定の確認 |
| `docs/` | 設計書、手順書、テスト計画、README の画像 |

`android/app/src/main/res/drawable/` のアイコンは、`ic_launcher_foreground.xml` と `ic_sort_title_*.xml`（自作）を除き Google の Material Icons（Apache License 2.0）による。`ic_sort_manual.xml` は、Material Icons の手の絵に矢印を足したもの。

## コミットしないもの

`.gitignore` 済み。どれもリポジトリの外（パスワードマネージャーなど）で管理する。

- `android/app/google-services.json`
- 署名鍵（`*.jks`）と `android/keystore.properties`
- サービスアカウントの鍵 JSON（Workers のシークレットに登録したら PC から消す）
- `worker/.dev.vars`
- `firebase/.firebaserc`（Firebase のプロジェクト ID が入る。`wrangler.jsonc` などコミットするファイルにも、ID を書かない）

## 必要な環境

| 必要なもの | 使う場面 | 補足 |
|---|---|---|
| JDK | Gradle、Firebase エミュレータ | Android Studio 同梱のものを使う。場所を `JAVA_HOME` に設定する |
| Android SDK | Gradle、E2E | `android/local.properties` に `sdk.dir` が無ければ、場所を `ANDROID_HOME` に設定する |
| Node.js | `worker/`、`firebase/` | それぞれのフォルダで `npm install` |
| Python 3 | `scripts/` | `python3` という名前で実行できること |
| GNU の `timeout` | `scripts/e2e.sh`、`scripts/screenshots.sh` | macOS では `brew install coreutils` で入れる |
| API 37 の Android エミュレータ | E2E、動作確認 | AVD 名は `familytodo_api37` |

### OS ごとの対応範囲

| やること | macOS | Windows |
|---|---|---|
| Android Studio での編集とビルド | できる | できる見込み（未確認） |
| Android 単体、Worker 単体を個別のコマンドで動かす | できる | できる見込み（未確認）。`./gradlew` は PowerShell では `.\gradlew.bat` と読み替える |
| `scripts/`（`check.sh`、E2E、スクリーンショット） | できる | 未対応。macOS で行う |
| `firebase/` の `npm test`、`worker/` の `test:emulator` と `dev:emulator` | できる | 未対応（コマンドが sh の書き方に頼っている）。macOS で行う |

### 場所の設定

どちらも、標準の場所にインストールしたときの値。

macOS（`~/.zshrc` など）:

```
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME="$HOME/Library/Android/sdk"
```

Windows（PowerShell。ユーザーの環境変数に保存され、新しく開いたターミナルから効く）:

```
[Environment]::SetEnvironmentVariable("JAVA_HOME", "C:\Program Files\Android\Android Studio\jbr", "User")
[Environment]::SetEnvironmentVariable("ANDROID_HOME", "$env:LOCALAPPDATA\Android\Sdk", "User")
```

`scripts/` のスクリプトは、どちらも指定が無ければ macOS の既定値を使う。

Claude Code に `JAVA_HOME` が渡らないときは、各自の `~/.claude/settings.json` の `env` に書く。場所は OS で違うので、リポジトリの `.claude/settings.json` には書かない。`.claude/settings.local.json` は新しい worktree に引き継がれないので使わない。

```
"env": { "JAVA_HOME": "/Applications/Android Studio.app/Contents/jbr/Contents/Home" }
```

### うまく動かないとき

- Firebase エミュレータが `java -version` で失敗する: `JAVA_HOME` が無い（macOS の `/usr/bin/java` は `JAVA_HOME` を見る）
- Gradle が「SDK location not found」で止まる: `ANDROID_HOME` が無く、`android/local.properties` にも `sdk.dir` の行が無い。`local.properties` を書き換えたときに `sdk.dir` を消していないかを見る

## アプリのビルド（`android/`）

```
cd android
./gradlew :app:assembleDebug        # デバッグ版の APK
```

- `app/google-services.json` を置くと Google Services プラグインが有効になる。無くてもビルドは通るが Firebase は動かない
- `local.properties`（`android/` 直下）に、Android SDK の場所と Workers の URL を書く。`sdk.dir` は Android Studio が自動で書くので、すでにあれば消さずに `familytodo.workerBaseUrl` の行だけを足す。`ANDROID_HOME` を設定してあれば、`sdk.dir` は無くてもよい

  ```
  sdk.dir=/Users/<ユーザー名>/Library/Android/sdk
  familytodo.workerBaseUrl=https://family-todo-workers.<サブドメイン>.workers.dev
  ```

- リリース署名は `keystore.properties`（`android/` 直下）に書く:

  ```
  storeFile=../path/to/family-todo-release.jks
  storePassword=...
  keyAlias=release
  keyPassword=...
  ```

  `storeFile` は `android/` からの相対パス。`storePassword` と `keyPassword` には、同じキーストアのパスワードを書く（`docs/server-setup.md` の1章の手順で作った鍵では、2つは同じになる）。
- リリース版は `scripts/check_release.sh` で作る。署名の確認と実機への入れ方は `docs/server-setup.md` の7章

## サーバー側の反映（`worker/` と `firebase/`）

初回の準備（ログイン、プロジェクト ID、シークレット）は `docs/server-setup.md` の4章と6章。

```
(cd worker && npm run deploy)      # Worker を公開
(cd firebase && npm run deploy)    # ルールとインデックスを反映
```

## バックアップ（書き出しと読み込み）

家族のカテゴリとTODOを JSON に書き出し、あとで読み込む管理者用のツール（`worker/tools/backup.ts`、設計書には載せていない）。誤操作や不具合の前に取っておく、別のアプリからの移行に使う、が主な用途。

```
cd worker
export FIREBASE_PROJECT_ID=<プロジェクトID>
export ACCESS_TOKEN=$(gcloud auth print-access-token)   # 管理者の Google アカウントでログイン済みのこと
npm run backup -- export <familyId> [出力ファイル]
npm run backup -- import <familyId> <ファイル> [--overwrite] [--dry-run]
```

- `familyId` は Firebase コンソールの `families` で確かめる
- サービスアカウントの鍵は使わない（PC に置かない方針、設計書12章）。管理者のアカウントのアクセストークンを使う
- エミュレータには、`FIRESTORE_EMULATOR_HOST` と `demo-` で始まる `FIREBASE_PROJECT_ID` を設定すれば向く
- 書き出したファイルには家族のTODOが入る。`family-todo-backup-*.json` は `.gitignore` 済みだが、公開しない場所に置く
- 読み込みは、まず `--dry-run` で件数を見る。同じ ID があれば飛ばし、`--overwrite` を付けると上書きする。内容に問題があれば何も書かず、問題をすべて表示する
- 読み込んだ項目は `updatedAt` と家族の `changedAt` を今にするので、端末は次の取得で気づく（通知は送らない）
- 家族にいない割当者は未設定にする。TODO の `id` は省略でき、省くと新しい ID を振る（ほかのアプリからの移行用。変換は変換側で作り、この形式の JSON にする）
- ファイルの形は `src/backup.ts` の `Backup`。`format` が `family-todo-backup`、`version` が `1`

## テストの実行

ふだんは `scripts/check.sh` でまとめて流す。結果はスイートごとの件数と失敗の中身だけを出し、詳しいログは `$TMPDIR/family-todo-check/` に残す。JDK と Android SDK の場所は、指定が無ければ既定値を使う。

| 段階 | 中身 | 時間の目安 |
|---|---|---|
| `scripts/check.sh`（quick） | Android の単体テストと lint、Worker の型検査と ESLint と単体テスト | 約10秒（ビルド済みのとき） |
| `scripts/check.sh full` | quick に加えて、Worker の結合テストと Firestore ルールのテスト | 約1分 |
| `scripts/check.sh e2e` | E2E | 約8分（85件。2026-12-28） |
| `scripts/check.sh all` | full と e2e | 約9分 |

`full`、`e2e`、`all`、`scripts/e2e.sh`、`scripts/screenshots.sh` は、エミュレータを取り合わないよう、この PC で同時に1つしか動かない（worktree が違っても同じ）。
- 使用中なら、使っている処理を表示して終わる（終了コード 75）。最初の引数か段階のあとに `--wait` を付けると、空くまで待つ
- `full` と `all` は自分で Firebase エミュレータを起動するので、8080 番が使用中（動作確認用に動かしたままのときなど）なら、始めずに失敗で終わる（終了コード 1）。`--wait` を付けても、空くのは待たない
- 順番待ちの間と実行中、終わってから2分間は、自動スリープを防ぐ（macOS のみ。次のテストとの間で防止が途切れると、すぐスリープに入ることがあるため）。ふたを閉じたときのスリープは防げない
- E2E は20分で終わらなければ失敗にする。`FAMILY_TODO_E2E_TIMEOUT=40m` のように変えられる
  - 全体を流すときは20分より短くしない。14分に縮めたら、正常に進んでいるのに終盤で打ち切られた（2026-12-24）
  - 目安は、スクリプトが起動した画面なしのエミュレータ（GPU の描画）での時間。画面付きで動かしていたものを使い回すと、時間が変わることがある
  - テストを足したり減らしたりして時間が変わったら、上の目安と件数、測った日を書き換える。CLAUDE.md の「見込みの2倍」の判断に使うため
  - 打ち切られたら、流し直す前に、`android/app/build/outputs/androidTest-results/connected/debug/` の端末ごとの logcat を見る。`TestRunner: finished` の無いファイルが、打ち切られたときに動いていたテスト。その開始時刻が打ち切りの直前なら、止まったのではなく遅いだけ
- 画面操作のテストが続けて失敗したり、スクリーンショットが暗くなったりしたら、「システム UI は応答していません」が出ていないか見る（`adb shell dumpsys window | grep mCurrentFocus` に `Application Not Responding` と出る）。エミュレータの起動直後に重いと出て、閉じるまで残り、アプリからフォーカスを奪う
  - 対処: テストを止め、エミュレータだけを先に起動し、1〜2分待ってダイアログが無いことを確かめてから流す（スクリプトは動いているエミュレータを使い回す）

E2E で画面の要素を待つときは、出たことを `AppDriver.exists()`、消えたことを `AppDriver.absent()` で確かめる。画面の切り替え中は Compose の画面が1つも無い瞬間があり、`!exists()` だと、消えていなくても通ってしまう。

個別に動かすときのコマンドは次のとおり。ロックがかからないので、エミュレータを使うものは `scripts/test_lock.py --wait -- <コマンド>` で包む。

| テスト | 実行 |
|---|---|
| Android 単体 | `cd android && ./gradlew testDebugUnitTest lintDebug` |
| 順番待ちとスリープ防止（`scripts/test_lock.py` を変えたとき）※ | `python3 scripts/test_lock_test.py` |
| 使う端末の選び方（`scripts/lib.sh` を変えたとき）※ | `python3 scripts/device_select_test.py` |
| リリース版の APK（配布する前。`google-services.json` が要る）※ | `scripts/check_release.sh` |
| Worker 単体 | `cd worker && npm run typecheck && npm run lint && npm test` |
| Worker 結合（Firestore エミュレータ） | `cd worker && npm run test:emulator` |
| Firestore ルール | `cd firebase && npm test` |
| E2E | 下の「E2E テスト」 |

※ は `check.sh` に入れていない。

同期のランダム試験は `test/random-sync` ブランチに置いてある（`main` には入れない。消さない）。同期の処理を大きく変えたときに、`main` へ rebase して `scripts/monkey.sh` で流す。

`worker/` の `npm test` は、エミュレータが無いと結合テストを飛ばす（skipped と表示され、失敗にはならない）。結合テストは `npm run test:emulator` で必ず動かす。

## E2E テスト

`scripts/e2e.sh`（または `scripts/check.sh e2e`）を実行する。次の順に進める。
1. Android エミュレータが動いていなければ、`familytodo_api37` を画面なしで起動する（別の AVD は `FAMILY_TODO_AVD` で指定）
   - 描画には Mac の GPU を使う（`-gpu host`）。画面なしの既定（`auto`）は CPU で描くので、約1.5倍の時間がかかり、ほかのビルドと重なるとさらに遅くなる
   - 描画の乱れや起動の失敗で GPU を疑うときは、`FAMILY_TODO_GPU=auto` を付けて、CPU の描画と比べる。すでに動いているエミュレータには効かない
2. Firebase エミュレータ（Firestore、Auth）と Worker（`npm run dev:emulator`）が動いていなければ起動する
3. `adb reverse` をする
4. `connectedDebugAndroidTest` をエミュレータ向けの設定で実行する
5. 自分で起動したもの（エミュレータ、Worker、Firebase エミュレータ）を止める。もとから動いていたものは残す

テストのたびに、アプリのデータとエミュレータの中身を消す。

実機がつながっていても使わない（`scripts/screenshots.sh` も同じ）。実機で動かすときは、`FAMILY_TODO_DEVICE=<シリアル番号>`（`adb devices` で出るもの）を付ける。その端末のアプリのデータは消え、終わるとアプリも消えることがあるので、ふだん使いの端末では動かさない。特に、まだサーバーに送っていない操作（オフライン中の追加、編集、完了など）は、消えると元に戻せない。スクリプトを通さずに `./gradlew connectedDebugAndroidTest` を直接動かすと、この保護は効かない。

1件だけ動かすときは、引数でクラスとテストの名前を渡す（`--tests` は使えない）:

```
scripts/e2e.sh -Pandroid.testInstrumentationRunnerArguments.class=jp.yoh.android.familytodo.e2e.FamilyTodoE2ETest#todoLifecycle
```

結果は `android/app/build/outputs/androidTest-results/connected/debug/` に出る。

## スクリーンショット

`scripts/screenshots.sh [出力先]` で、主な画面を24枚撮る。出力先を省くと `~/Downloads/family-todo-screenshots-<日時>/`。所要時間は約1分。

- E2E と同じく、手元のエミュレータにデモ用の家族と TODO を入れてから撮る。中身は `ScreenshotTour`（`android/app/src/androidTest/.../screenshots/`）
- 撮るのは、ログイン、家族の作成、一覧（自分の担当・重要・カテゴリ、完了直後と猶予期間の後、ダークモード）、並べ方、追加と編集のシート、共有から開いた追加シート、履歴、設定、カテゴリの削除、ウィジェット（最小の大きさ、広げて全件、表示対象の選択、ダークモード、背景をいちばん透かしたときのライトとダーク）
- ウィジェットは、テストの中の置き場（`WidgetPlace`）に出した本物を撮る。背景は単色で、ランチャーでの配置と見え方は手動で確かめる（`docs/test-plan.md`）
- ふだんの E2E では、ScreenshotTour は skipped になる
- 途中で失敗しても、それまでに撮れた画像は `android/app/build/outputs/connected_android_test_additional_output/` に残る（次に撮ると消える）
- 設定画面のあたりで止まり、20分で打ち切られることがある（2026-12-24 に起きた。原因は分かっていない。未対応）
- README の画像（`docs/images/screenshots.png`）は、`17_widget_all_rows.png`（下の空きを切り、左右は中央に置く）と `10_edit_sheet.png`（編集シートの部分だけ）を、どちらも 1080×981 に切り出して横につなぎ、全体を幅 1200、128色に減らしたもの。高精細の画面でぼやけにくいよう、表示される幅より大きくしてある。画面を大きく変えたら差し替える

## ローカルでの動作確認（本番の Firebase を使わない）

1. `cd firebase && npm run emulators`。Firestore は 8080、Auth は 9099、プロジェクトは `demo-family-todo`
2. `cd worker && npm run dev:emulator`
   - 127.0.0.1:8787 で動く
   - エミュレータ用のトークンは、`demo-` で始まるプロジェクトでだけ受け付ける
3. Android エミュレータで、次の3つのポートを `adb reverse` する:
   - `adb reverse tcp:8080 tcp:8080`
   - `adb reverse tcp:9099 tcp:9099`
   - `adb reverse tcp:8787 tcp:8787`
4. `cd android && ./gradlew installDebug -Pfamilytodo.useFirebaseEmulators=true -Pfamilytodo.workerBaseUrl=http://127.0.0.1:8787`
5. ログイン画面のエミュレータ用の欄に `parent@example.com` を入れる。このアカウントは家族を作れる

家族を作ったあと、`scripts/seed.sh` で動作確認用のダミーデータ（メンバー「パパ」と、期限切れ・今日・明日・年またぎ・履歴の完了などを含む24件）を入れられる。何度流しても件数は増えない。日付は実行した日からの相対なので、日が変わったら流し直す。接続先は 127.0.0.1:8080 の `demo-` プロジェクトだけ。`scripts/seed.sh --reset` で、下の2つ（Firestore と Auth）をまとめて消せる。

エミュレータの中身は次で消せる。
- Firestore: `curl -X DELETE "http://127.0.0.1:8080/emulator/v1/projects/demo-family-todo/databases/(default)/documents"`
- Auth: `curl -X DELETE "http://127.0.0.1:9099/emulator/v1/projects/demo-family-todo/accounts"`

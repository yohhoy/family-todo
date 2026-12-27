package jp.yoh.android.familytodo.e2e

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.StringRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.util.concurrent.CopyOnWriteArrayList
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.isOnline
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import org.junit.Assert.assertTrue

/**
 * E2E とスクリーンショットで共有する、アプリの画面操作。
 * 画面の文言はリソースから取り、文言を変えてもテストが壊れないようにする。
 * 通知の許可を求める画面が操作のじゃまをしないよう、先に許可しておく（[grantNotices] が false なら許可しない）。
 */
class AppDriver(private val compose: ComposeTestRule, grantNotices: Boolean = true) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context = instrumentation.targetContext
    val device: UiDevice = UiDevice.getInstance(instrumentation)

    init {
        if (grantNotices) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
    }

    fun s(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    // ----- 画面の操作 -----

    /** 並べ方のメニューを開くボタン。[mode] を渡すと、その並べ方を示しているものだけ */
    fun sortButton(@StringRes mode: Int? = null): SemanticsMatcher =
        (mode?.let(::listOf) ?: listOf(R.string.sort_manual, R.string.sort_title_asc, R.string.sort_title_desc))
            .map { hasContentDescription(s(R.string.sort, s(it))) }
            .reduce { a, b -> a or b }

    /**
     * エミュレータ用のアカウントでサインインし、家族を作って一覧画面まで進む。家族 ID を返す。
     * 割当者のない TODO も見えるよう、既定のカテゴリのタブを開いておく（起動時は「自分の担当」）。
     * onLogin と onSetup は、ログイン画面と家族の作成画面が出たときに呼ぶ（スクリーンショット用）
     */
    fun signInAndCreateFamily(nickname: String = "ママ", onLogin: () -> Unit = {}, onSetup: () -> Unit = {}): String {
        signIn(onLogin = onLogin)
        compose.onNode(hasText(s(R.string.setup_nickname)) and hasSetTextAction()).performTextReplacement(nickname)
        onSetup()
        compose.onNodeWithText(s(R.string.setup_create)).performClick()
        compose.waitUntil(30_000) { exists(hasContentDescription(s(R.string.add))) && exists(hasText(s(R.string.target_mine))) }
        val familyId = Backend.get("users/${uid()}")!!["familyId"] as String
        // 猶予期間は最長（10秒）にして、エミュレータが遅くても期間中に確かめ終わるようにする
        runBlocking { context.graph.repo.setGraceSeconds(Limits.MAX_GRACE_SECONDS) }
        assertTrue("起動時は「自分の担当」", exists(tab(s(R.string.target_mine)) and isSelected()))
        openTab(defaultCategoryName(familyId))
        return familyId
    }

    /** 一覧のタブを開く。カテゴリのタブは、読み込まれて出るまで待つ */
    fun openTab(name: String) {
        compose.waitUntil(30_000) { exists(tab(name)) }
        compose.onNode(tab(name)).performScrollTo().performClick()
        compose.waitUntil(5_000) { exists(tab(name) and isSelected()) }
    }

    /** エミュレータ用のアカウントでサインインし、家族の作成・参加の画面まで進む。email が null なら画面の初期値を使う */
    fun signIn(email: String? = null, onLogin: () -> Unit = {}) {
        compose.waitUntil(15_000) { exists(hasText(EMULATOR_SIGN_IN)) }
        if (email != null) compose.onNode(hasSetTextAction()).performTextReplacement(email)
        onLogin()
        compose.onNodeWithText(EMULATOR_SIGN_IN).performClick()
        compose.waitUntil(15_000) { exists(hasText(s(R.string.setup_create))) }
    }

    /** 2人目の家族を、アプリの人が発行した招待コードで参加させる */
    fun addFamilyMember(nickname: String): Backend.User {
        val code = Backend.worker("/invite", appUser(), JSONObject()).getString("code")
        val user = Backend.signUp("member@example.com")
        Backend.worker("/join", user, JSONObject().put("code", code).put("nickname", nickname))
        return user
    }

    fun uid(): String = FirebaseAuth.getInstance().currentUser!!.uid

    /** アプリでサインインしている人として Worker や Firestore を直接呼ぶための、IDトークン付きの利用者 */
    fun appUser(): Backend.User {
        val user = FirebaseAuth.getInstance().currentUser!!
        return Backend.User(user.uid, Tasks.await(user.getIdToken(false)).token!!)
    }

    /**
     * 家族の作成でできるカテゴリのうち、表示順の先頭（order は 0、次は 1）。
     * 一覧は ID 順で、ID はランダムなので、一覧の先頭とは限らない
     */
    private fun defaultCategory(familyId: String) =
        Backend.list("families/$familyId/categories").entries.minBy { (it.value["order"] as Number).toDouble() }

    fun defaultCategoryId(familyId: String): String = defaultCategory(familyId).key

    fun defaultCategoryName(familyId: String): String = defaultCategory(familyId).value["name"] as String

    fun addTodo(title: String) {
        compose.onNodeWithContentDescription(s(R.string.add)).performClick()
        submitAddSheet(title)
        compose.waitUntil(5_000) { exists(row(title)) }
    }

    /**
     * 追加シートが開き、キーボードに押し上げられて止まるまで待つ。編集シートでも、入力欄に触れたあとなら使える。
     * 動いている途中で押すと、押す間にチップやボタンが離れていき、押したことにならない
     */
    fun awaitAddSheet() {
        val title = hasText(s(R.string.title_hint)) and hasSetTextAction()
        compose.waitUntil(10_000) { exists(title) }
        compose.waitUntil(10_000) { instrumentation.uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } }
        var top = Float.NaN
        var since = 0L
        compose.waitUntil(10_000) {
            val now = SystemClock.uptimeMillis()
            val y = compose.onNode(title).fetchSemanticsNode().boundsInRoot.top
            if (y != top) {
                top = y
                since = now
            }
            now - since >= SHEET_STILL_MS
        }
    }

    /** 開いている追加シートに題名を入れて登録する */
    fun submitAddSheet(title: String) {
        awaitAddSheet()
        compose.onNode(hasText(s(R.string.title_hint)) and hasSetTextAction()).performTextInput(title)
        compose.onNodeWithText(s(R.string.add)).performClick()
    }

    /** 他のアプリの共有メニューで、このアプリを選んだことにする。公開した受け口を、OS に探させて開く */
    fun share(subject: String?, text: String) {
        context.startActivity(
            Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(context.packageName)
                .putExtra(Intent.EXTRA_SUBJECT, subject)
                .putExtra(Intent.EXTRA_TEXT, text)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** 行を長押しし、行の高さの rows 倍だけ縦に動かして離す（負の数なら上へ） */
    fun dragRow(title: String, rows: Float) {
        compose.onNode(row(title)).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200)
            val step = height * rows / DRAG_STEPS
            repeat(DRAG_STEPS) { moveBy(Offset(0f, step), delayMillis = 50) }
            advanceEventTime(500)
            up()
        }
        compose.waitForIdle()
    }

    /** 端末の文字サイズの設定。画面は作り直される。終わったら 1 に戻す */
    fun setFontScale(scale: Float) {
        device.executeShellCommand("settings put system font_scale $scale")
    }

    // ----- 通信とトースト -----

    /** オフラインにする（端末の接続と、Firestore の通信の両方） */
    fun goOffline() {
        device.executeShellCommand("cmd connectivity airplane-mode enable")
        runBlocking { FirebaseFirestore.getInstance().disableNetwork().await() }
        compose.waitUntil(10_000) { !context.isOnline() }
    }

    fun goOnline() {
        device.executeShellCommand("cmd connectivity airplane-mode disable")
        runBlocking { FirebaseFirestore.getInstance().enableNetwork().await() }
    }

    /**
     * 「更新あり」の通知が届いたことにする。FCM にはエミュレータが無いので、通知の受け手としてマニフェストに
     * 登録したサービスに、届いた内容を直接渡す。sender は送信元のインストール ID
     */
    fun receiveNotification(sender: String?) {
        val receiver = context.packageManager.queryIntentServices(
            Intent("com.google.firebase.MESSAGING_EVENT").setPackage(context.packageName),
            PackageManager.ResolveInfoFlags.of(0),
        ).maxBy { it.priority }.serviceInfo.name
        val service = Class.forName(receiver).getDeclaredConstructor().newInstance() as FirebaseMessagingService
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
            .apply { isAccessible = true }.invoke(service, context)
        val message = RemoteMessage.Builder("test").addData("type", "changed")
        sender?.let { message.addData("sender", it) }
        service.onMessageReceived(message.build())
    }

    /** これ以降に出たトーストの文を集める。トーストは別のウィンドウに短く出るだけなので、画面からは探さない */
    fun collectToasts(): List<String> {
        val toasts = CopyOnWriteArrayList<String>()
        instrumentation.uiAutomation.setOnAccessibilityEventListener { e ->
            if (e.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) e.text.mapTo(toasts) { it.toString() }
        }
        return toasts
    }

    /** 更新ボタンは取得中は押せないので、押せるまで待つ */
    fun tapRefresh() {
        compose.waitUntil(30_000) { exists(hasContentDescription(s(R.string.refresh)) and isEnabled()) }
        compose.onNodeWithContentDescription(s(R.string.refresh)).performClick()
    }

    fun refresh(untilShown: String) {
        tapRefresh()
        compose.waitUntil(30_000) { exists(row(untilShown)) }
    }

    fun openMenuItem(@StringRes item: Int) {
        compose.onNodeWithContentDescription(s(R.string.more)).performClick()
        compose.waitUntil(5_000) { exists(hasText(s(item))) }
        compose.onNodeWithText(s(item)).performClick()
    }

    fun openSettings() {
        openMenuItem(R.string.settings)
        compose.waitUntil(5_000) { exists(hasText(s(R.string.category_add))) }
    }

    /** 詳細設定のスライダーを動かして離す。label は、いまの値の入った見出し */
    fun setSlider(label: String, value: Float) {
        compose.onNode(hasContentDescription(label) and SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
    }

    /** 編集シートを戻るで閉じる（キーボードが出ていれば、1回目はキーボードが閉じる） */
    fun closeSheet() {
        repeat(3) {
            if (absent(hasText(s(R.string.delete)))) return
            device.pressBack()
            // キーボードだけが閉じたなら、シートは残る。閉じたかどうかを短く待って確かめる
            runCatching { compose.waitUntil(1_000) { absent(hasText(s(R.string.delete))) } }
        }
        compose.waitUntil(5_000) { absent(hasText(s(R.string.delete))) }
    }

    // ----- 画面の要素 -----

    /** 一覧の行（行全体がクリックでき、タイトルとカテゴリ名を含む） */
    fun row(title: String) = hasText(title) and hasClickAction() and not(hasSetTextAction()) and isPlaced()

    /** 画面に置かれている。タブを切り替えると、通り過ぎたページの行が、置かれていないのに要素としては残ることがある */
    private fun isPlaced() = SemanticsMatcher("画面に置かれている") { it.layoutInfo.isPlaced }

    /** 一覧の上部のタブ（行のカテゴリ名と区別する） */
    fun tab(name: String) = hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    /** 設定画面のカテゴリと履歴の行は1つのノードにまとまっていないので、名前と同じ高さにあるボタンを選ぶ */
    fun buttonBeside(@StringRes description: Int, name: String): SemanticsNodeInteraction {
        compose.waitUntil(5_000) { exists(hasText(name)) }
        val center = compose.onNode(hasText(name)).fetchSemanticsNode().boundsInRoot.center.y
        val node = compose.onAllNodes(hasContentDescription(s(description))).fetchSemanticsNodes()
            .first { center in it.boundsInRoot.top..it.boundsInRoot.bottom }
        return compose.onNode(SemanticsMatcher("${s(description)}ボタン #${node.id}") { it.id == node.id })
    }

    fun categoryDeleteButton(name: String): SemanticsNodeInteraction = buttonBeside(R.string.delete, name)

    /** 行の中のボタン（完了・重要） */
    fun button(@StringRes description: Int, title: String) =
        hasContentDescription(s(description)) and hasAnyAncestor(hasText(title)) and isPlaced()

    /** 編集シートの完了のチェック（後ろの一覧の行のチェックと区別する） */
    fun sheetCheckbox(@StringRes description: Int) =
        hasContentDescription(s(description)) and hasAnySibling(hasText(s(R.string.title_hint)) and hasSetTextAction())

    fun top(title: String): Float = compose.onNode(row(title)).boundsTop()

    /** 画面に出ているか。画面の切り替え中など、Compose の画面が1つも無い間は false */
    fun exists(matcher: SemanticsMatcher): Boolean =
        compose.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    /**
     * 画面はあって、その中に出ていないか。消えたことは !exists() ではなく、これで確かめる。
     * 切り替え中は何も出ていないので、!exists() だと、消えていなくても通ってしまう
     */
    fun absent(matcher: SemanticsMatcher): Boolean = try {
        compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty()
    } catch (e: IllegalStateException) {
        if (e.message?.startsWith(NO_SCREEN) != true) throw e
        false
    }

    fun SemanticsNode.texts(): List<String> =
        config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text }

    /** 画面に出ている文字列のうち、prefix で始まるものから prefix を除いた部分（招待コードなど） */
    fun textAfter(prefix: String): String {
        val m = SemanticsMatcher("「$prefix」で始まる") { n -> n.texts().any { it.startsWith(prefix) } }
        compose.waitUntil(10_000) { exists(m) }
        return compose.onNode(m).fetchSemanticsNode().texts().first { it.startsWith(prefix) }.removePrefix(prefix)
    }

    private fun SemanticsNodeInteraction.boundsTop(): Float = fetchSemanticsNode().boundsInRoot.top

    private fun not(m: SemanticsMatcher): SemanticsMatcher = SemanticsMatcher("NOT (${m.description})") { !m.matches(it) }

    companion object {
        /** ログイン画面のエミュレータ用ボタン（デバッグ版だけにあり、リソースにない） */
        const val EMULATOR_SIGN_IN = "エミュレータでサインイン"
        private const val DRAG_STEPS = 20
        /** Compose の画面が1つも無いときに、Compose のテストが投げる例外の文の始まり */
        private const val NO_SCREEN = "No compose hierarchies found"
        /** この間シートの位置が変わらなければ、止まったとみなす */
        private const val SHEET_STILL_MS = 300L
    }
}

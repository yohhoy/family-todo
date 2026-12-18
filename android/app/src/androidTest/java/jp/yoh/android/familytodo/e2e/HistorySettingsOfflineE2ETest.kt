package jp.yoh.android.familytodo.e2e

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FirebaseFirestore
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.isOnline
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 履歴、設定（ニックネーム・猶予期間）、オフラインでの操作の E2E。実行方法は FamilyTodoE2ETest と同じ */
@RunWith(AndroidJUnit4::class)
class HistorySettingsOfflineE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)

    @Before
    fun setUp() {
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    @After
    fun backOnline() {
        if (!BuildConfig.USE_FIREBASE_EMULATORS) return
        app.device.executeShellCommand("cmd connectivity airplane-mode disable")
        runBlocking { FirebaseFirestore.getInstance().enableNetwork().await() }
    }

    /** 完了した TODO は、完了者と日時を付けて履歴に出る（設計書3章） */
    @Test
    fun completedTodosAppearInHistory() {
        with(app) {
            signInAndCreateFamily(nickname = "ママ")
            addTodo("Wash car")
            compose.onNode(button(R.string.mark_done, "Wash car")).performClick()
            compose.waitUntil(5_000) { exists(button(R.string.mark_undone, "Wash car")) }

            openMenuItem(R.string.history)
            val doneBy = s(R.string.history_done_by, "ママ", "")
            compose.waitUntil(15_000) {
                exists(hasText("Wash car")) &&
                    exists(SemanticsMatcher("完了者") { n -> n.texts().any { it.contains(doneBy.trim()) } })
            }
        }
    }

    /** ニックネームの変更は家族のドキュメントに書かれ、猶予期間を0秒にすると完了がすぐ移る（設計書3章・6章） */
    @Test
    fun nicknameAndGraceSettings() {
        with(app) {
            val familyId = signInAndCreateFamily(nickname = "ママ")
            val uid = uid()
            openSettings()
            compose.onNodeWithText(s(R.string.advanced)).performClick()

            compose.onNode(hasText(s(R.string.nickname)) and hasSetTextAction()).performTextReplacement("おかあさん")
            compose.onNodeWithText(s(R.string.save)).performClick()
            Backend.await(what = "ニックネームの保存") {
                @Suppress("UNCHECKED_CAST")
                (Backend.get("families/$familyId")?.get("memberNames") as Map<String, Any?>?)?.takeIf { it[uid] == "おかあさん" }
            }

            compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
                .performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
            compose.waitUntil(5_000) { exists(hasText(s(R.string.grace_seconds, 0))) }
            compose.waitUntil(5_000) { runBlocking { context.graph.store.current().settings.graceSeconds } == 0 }

            compose.onNodeWithContentDescription(s(R.string.back)).performClick()
            addTodo("A")
            addTodo("B")
            assertTrue(top("B") < top("A"))
            compose.onNode(button(R.string.mark_done, "B")).performClick()
            // 猶予期間が無いので、待たずに完了済みの位置（下）へ移る
            compose.waitUntil(2_000) { top("B") > top("A") }
        }
    }

    /**
     * オフラインの間の操作は端末内に残り、つながったら送られる。
     * その間に家族が削除した TODO への操作は、突き合わせで端末からも消える（設計書8章・11章）
     */
    @Test
    fun offlineOperationsAreSentAndReconciledWhenBackOnline() {
        with(app) {
            val familyId = signInAndCreateFamily(nickname = "ママ")
            addTodo("Milk")
            val milkId = Backend.await(what = "Milk の保存") { todoId(familyId, "Milk") }
            val code = Backend.worker("/invite", appUser(), JSONObject()).getString("code")
            val papa = Backend.signUp("papa@example.com")
            Backend.worker("/join", papa, JSONObject().put("code", code).put("nickname", "パパ"))

            // オフラインにする（端末の接続と、Firestore の通信の両方）
            device.executeShellCommand("cmd connectivity airplane-mode enable")
            runBlocking { FirebaseFirestore.getInstance().disableNetwork().await() }
            compose.waitUntil(10_000) { !context.isOnline() }

            compose.onNodeWithContentDescription(s(R.string.refresh)).performClick()
            // 実行中の取得（起動時のトピック登録待ちなど）が終わるまで待たされることがある
            compose.waitUntil(30_000) { exists(hasText(s(R.string.offline_cannot_refresh))) }

            addTodo("Bread")
            compose.onNode(button(R.string.important_off, "Milk")).performClick()
            compose.waitUntil(5_000) { exists(button(R.string.important_on, "Milk")) }
            assertNull("オフラインの間はサーバーに届かない", todoId(familyId, "Bread"))
            Backend.markDeletedAs(papa, familyId, milkId)

            // つながったら送られ、削除済みの TODO への操作は端末から消える
            device.executeShellCommand("cmd connectivity airplane-mode disable")
            runBlocking { FirebaseFirestore.getInstance().enableNetwork().await() }
            Backend.await(timeoutMs = 30_000, what = "Bread の送信") { todoId(familyId, "Bread") }
            compose.waitUntil(40_000) { !exists(row("Milk")) }
            assertTrue(exists(row("Bread")))
            assertEquals(true, Backend.get("families/$familyId/todos/$milkId")?.get("deleted"))
        }
    }

    private fun todoId(familyId: String, title: String): String? =
        Backend.list("families/$familyId/todos").entries.firstOrNull { it.value["title"] == title }?.key
}

package jp.yoh.android.familytodo.e2e

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.ui.formatDue
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 割当者と期限日、追加の初期値、カテゴリの管理、家族から外れた人の E2E。実行方法は FamilyTodoE2ETest と同じ */
@RunWith(AndroidJUnit4::class)
class FieldsCategoriesMembersE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)

    @Before
    fun setUp() {
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    /** 編集シートで割当者と期限日を付け、外す（設計書3章） */
    @Test
    fun assigneeAndDueDateAreSetAndCleared() {
        with(app) {
            val familyId = signInAndCreateFamily(nickname = "ママ")
            val uid = uid()
            addTodo("Milk")

            openEditSheet("Milk")
            compose.onNodeWithText(s(R.string.assignee_none)).performClick()
            compose.waitUntil(5_000) { exists(hasText("ママ")) }
            compose.onNodeWithText("ママ").performClick()
            compose.onNodeWithText(s(R.string.due_none)).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.clear))) }
            // 日付の選択は、期限が無ければ今日から始まる
            val today = LocalDate.now()
            compose.onNodeWithText(s(R.string.ok)).performClick()
            compose.waitUntil(5_000) { !exists(hasText(s(R.string.clear))) }
            closeSheet()
            Backend.await(what = "割当者と期限日の保存") {
                todo(familyId, "Milk")?.takeIf { it["assigneeUid"] == uid && it["dueDate"] == today.toString() }
            }
            compose.waitUntil(5_000) { exists(row("Milk") and hasText(formatDue(today.toString(), today))) }

            openEditSheet("Milk")
            compose.onNodeWithText("ママ").performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.assignee_none))) }
            compose.onNodeWithText(s(R.string.assignee_none)).performClick()
            // 行にも同じ日付があるので、最後に描かれたシートのチップを押す
            compose.onAllNodesWithText(formatDue(today.toString(), today)).onLast().performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.clear))) }
            compose.onNodeWithText(s(R.string.clear)).performClick()
            closeSheet()
            Backend.await(what = "割当者と期限日の解除") {
                todo(familyId, "Milk")?.takeIf { it["assigneeUid"] == null && it["dueDate"] == null }
            }
        }
    }

    /** 追加の初期値は、開いていたタブに合わせる（設計書6章） */
    @Test
    fun newTodoStartsFromTheOpenTab() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val me = appUser()
            Backend.addCategoryAs(me, familyId, "school", "School", order = 1.0)
            Backend.addTodoAs(me, familyId, "school", "seed", "Seed")
            refresh(untilShown = "Seed")

            compose.onNode(tab("School")).performClick()
            addTodo("Notebook")
            val notebook = Backend.await(what = "Notebook の保存") { todo(familyId, "Notebook") }
            assertEquals("school", notebook["categoryId"])
            assertEquals(null, notebook["assigneeUid"])

            compose.onNode(tab(s(R.string.target_mine))).performClick()
            addTodo("Call grandma")
            val call = Backend.await(what = "Call grandma の保存") { todo(familyId, "Call grandma") }
            assertEquals(me.uid, call["assigneeUid"])
            assertEquals("最後に使ったカテゴリ", "school", call["categoryId"])
        }
    }

    /** カテゴリの名前の変更と並べ替え（設計書3章・6章） */
    @Test
    fun categoriesAreRenamedAndReordered() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val defaultName = defaultCategoryName(familyId)
            val defaultId = Backend.list("families/$familyId/categories").keys.first()
            val me = appUser()
            Backend.addCategoryAs(me, familyId, "school", "School", order = 1.0)
            Backend.addTodoAs(me, familyId, "school", "seed", "Seed")
            refresh(untilShown = "Seed")

            openSettings()
            categoryButton(R.string.category_rename, defaultName).performClick()
            compose.waitUntil(5_000) { exists(hasSetTextAction()) }
            compose.onNode(hasSetTextAction()).performTextReplacement("Home")
            compose.onNodeWithText(s(R.string.ok)).performClick()
            compose.waitUntil(5_000) { exists(hasText("Home")) && !exists(hasText(defaultName)) }
            Backend.await(what = "カテゴリ名の保存") {
                Backend.get("families/$familyId/categories/$defaultId")?.takeIf { it["name"] == "Home" }
            }

            categoryButton(R.string.category_up, "School").performClick()
            Backend.await(what = "カテゴリの並び順の保存") {
                val c = Backend.list("families/$familyId/categories")
                c.takeIf { order(it.getValue("school")) < order(it.getValue(defaultId)) }
            }

            // 一覧のタブも新しい名前と順番になる
            device.pressBack()
            compose.waitUntil(5_000) { exists(tab("Home")) && exists(tab("School")) }
            compose.waitUntil(5_000) { left(tab("School")) < left(tab("Home")) }
        }
    }

    /** 外れた家族は「（退出したメンバー）」と出る。自分が外れたら参加画面になる（設計書2章・13章） */
    @Test
    fun removedMembers() {
        with(app) {
            val familyId = signInAndCreateFamily(nickname = "ママ")
            val code = Backend.worker("/invite", appUser(), JSONObject()).getString("code")
            val papa = Backend.signUp("papa@example.com")
            Backend.worker("/join", papa, JSONObject().put("code", code).put("nickname", "パパ"))
            val categoryId = Backend.list("families/$familyId/categories").keys.first()
            Backend.addTodoAs(papa, familyId, categoryId, "open", "Fix bike", assigneeUid = papa.uid)
            Backend.addTodoAs(papa, familyId, categoryId, "done", "Wash car", done = true)
            refresh(untilShown = "Fix bike")
            compose.waitUntil(5_000) { exists(row("Fix bike") and hasText("パ")) }

            Backend.removeMember(familyId, papa.uid)
            tapRefresh()
            // 割当者のまま残り、頭文字は「?」になる
            compose.waitUntil(30_000) { exists(row("Fix bike") and hasText("?")) }
            openEditSheet("Fix bike")
            compose.waitUntil(5_000) { exists(hasText(LocalState.LEFT_MEMBER)) }
            closeSheet()
            openMenuItem(R.string.history)
            compose.waitUntil(15_000) {
                exists(SemanticsMatcher("退出した完了者") { n -> n.texts().any { LocalState.LEFT_MEMBER in it } })
            }
            device.pressBack()

            Backend.removeMember(familyId, uid())
            tapRefresh()
            compose.waitUntil(30_000) { exists(hasText(s(R.string.setup_not_member))) && exists(hasText(s(R.string.setup_join))) }
        }
    }

    private fun AppDriver.openEditSheet(title: String) {
        compose.onNode(row(title)).performClick()
        compose.waitUntil(5_000) { exists(hasText(s(R.string.delete))) }
    }

    private fun left(m: SemanticsMatcher): Float = compose.onNode(m).fetchSemanticsNode().boundsInRoot.left

    private fun order(category: Map<String, Any?>): Double = (category["order"] as Number).toDouble()

    private fun todo(familyId: String, title: String): Map<String, Any?>? =
        Backend.list("families/$familyId/todos").values.firstOrNull { it["title"] == title }
}

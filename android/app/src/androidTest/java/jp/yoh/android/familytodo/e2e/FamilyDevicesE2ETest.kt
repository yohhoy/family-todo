package jp.yoh.android.familytodo.e2e

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 家族の2台の端末の間の E2E。もう1台の操作は Backend で代わりをする。
 * 通知（FCM）はエミュレータに無いので、更新ボタンで取り込む。実行方法は FamilyTodoE2ETest と同じ
 */
@RunWith(AndroidJUnit4::class)
class FamilyDevicesE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)

    @Before
    fun setUp() {
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    /** 2台目が参加画面で招待コードを入れて参加し、家族の TODO とメンバーが出る（設計書2章・3章） */
    @Test
    fun joinsAFamilyWithAnInviteCode() {
        with(app) {
            val parent = Backend.signInWithGoogle("parent@example.com")
            val familyId = Backend.worker("/families/create", parent, JSONObject().put("nickname", "ママ")).getString("familyId")
            val categoryId = defaultCategoryId(familyId)
            Backend.addTodoAs(parent, familyId, categoryId, "milk", "Buy milk")
            val code = Backend.worker("/invite", parent, JSONObject()).getString("code")

            signIn("child@example.com")
            compose.onNode(hasText(s(R.string.setup_nickname)) and hasSetTextAction()).performTextReplacement("ぼく")
            compose.onNode(hasText(s(R.string.setup_code)) and hasSetTextAction()).performTextReplacement(code)
            compose.onNodeWithText(s(R.string.setup_join)).performScrollTo().performClick()
            openTab(defaultCategoryName(familyId))
            compose.waitUntil(30_000) { exists(row("Buy milk")) }

            compose.onNode(row("Buy milk")).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.assignee_none))) }
            compose.onNodeWithText(s(R.string.assignee_none)).performClick()
            compose.waitUntil(5_000) { exists(hasText("ママ")) && exists(hasText("ぼく")) }
            assertEquals(
                mapOf(parent.uid to "ママ", uid() to "ぼく"),
                Backend.get("families/$familyId")!!["memberNames"],
            )
        }
    }

    /** もう1台でのカテゴリの名前の変更と並べ替え、ニックネームの変更が、こちらの端末に出る（設計書3章・6章・8章） */
    @Test
    fun renamesAndCategoryOrderArrive() {
        with(app) {
            val familyId = signInAndCreateFamily(nickname = "ママ")
            val defaultName = defaultCategoryName(familyId)
            val papa = addFamilyMember("パパ")
            Backend.addCategoryAs(papa, familyId, "school", "School", order = 0.5)
            tapRefresh()
            compose.waitUntil(30_000) { exists(tab("School")) }

            Backend.updateCategoryAs(papa, familyId, "school", "Music", order = -1.0)
            Backend.changeNicknameAs(papa, familyId, "おとうさん")
            tapRefresh()
            compose.waitUntil(30_000) { exists(tab("Music")) && absent(tab("School")) }
            compose.waitUntil(5_000) { bounds(tab("Music")).left < bounds(tab(defaultName)).left }
            assertTrue("並べ替えられても、選んだタブは変わらない", exists(tab(defaultName) and isSelected()))

            compose.onNodeWithContentDescription(s(R.string.add)).performClick()
            awaitAddSheet()
            compose.onNodeWithText(s(R.string.assignee_none)).performClick()
            compose.waitUntil(5_000) { exists(hasText("おとうさん")) && absent(hasText("パパ")) }
            // 選択肢、キーボード、シートの順に閉じる
            repeat(4) {
                if (exists(hasText(s(R.string.title_hint)))) {
                    device.pressBack()
                    runCatching { compose.waitUntil(1_000) { absent(hasText(s(R.string.title_hint))) } }
                }
            }

            openSettings()
            compose.waitUntil(5_000) { exists(hasText("Music")) && exists(hasText(defaultName)) }
            compose.waitUntil(5_000) { bounds(hasText("Music")).top < bounds(hasText(defaultName)).top }
        }
    }

    /**
     * 長押しドラッグでの並べ替え（設計書4章）。同じグループの中だけで動き、手動順のときだけできる。完了済は動かせない。
     * 結果はサーバーに書かれ、もう1台での並べ替えもこちらに出る
     */
    @Test
    fun draggingReordersWithinTheGroup() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = defaultCategoryId(familyId)
            val papa = addFamilyMember("パパ")
            Backend.addTodoAs(papa, familyId, categoryId, "star", "Star", important = true, assigneeUid = uid(), order = 0.0)
            for ((i, t) in listOf("Apple", "Banana", "Cherry").withIndex()) {
                Backend.addTodoAs(papa, familyId, categoryId, t.lowercase(), t, assigneeUid = uid(), order = i + 1.0)
            }
            Backend.addCategoryAs(papa, familyId, "school", "School", order = 0.5)
            Backend.addTodoAs(papa, familyId, "school", "math", "Math", assigneeUid = uid(), order = 0.25)
            // 完了済は完了の新しい順なので、Washed が上になる
            Backend.addTodoAs(papa, familyId, categoryId, "paid", "Paid", done = true, assigneeUid = uid(), order = 20.0)
            Backend.addTodoAs(papa, familyId, categoryId, "washed", "Washed", done = true, assigneeUid = uid(), order = 11.0)
            // カテゴリをまたいで並ぶ「自分の担当」で動かす
            openTab(s(R.string.target_mine))
            refresh(untilShown = "Washed")
            awaitOrder("Star", "Math", "Apple", "Banana", "Cherry", "Washed", "Paid")

            // いちばん上まで動かしても、重要のグループより上には行かない
            dragRow("Cherry", rows = -5f)
            awaitOrder("Star", "Cherry", "Math", "Apple", "Banana")
            Backend.await(what = "順番の保存") {
                val todos = Backend.list("families/$familyId/todos")
                todos.takeIf { order(it.getValue("cherry")) < order(it.getValue("apple")) }
            }

            Backend.reorderTodoAs(papa, familyId, "banana", order = -50.0)
            tapRefresh()
            awaitOrder("Star", "Banana", "Cherry", "Math", "Apple", timeoutMs = 30_000)

            // 完了済は動かせない。書き込みは順に送られるので、次の並べ替えが届いたあとにサーバーで確かめる
            dragRow("Paid", rows = -1f)
            awaitOrder("Star", "Banana", "Cherry", "Math", "Apple", "Washed", "Paid")

            // カテゴリのタブで動かしても、そこに出ていない TODO（Math）の順番は変わらず、「自分の担当」でも動かした先の2件の間に入る
            openTab(defaultCategoryName(familyId))
            compose.waitUntil(5_000) { absent(row("Math")) }
            awaitOrder("Star", "Banana", "Cherry", "Apple")
            dragRow("Banana", rows = 1f)
            awaitOrder("Star", "Cherry", "Banana", "Apple")
            val moved = Backend.await(what = "カテゴリのタブでの順番の保存") {
                val orders = Backend.list("families/$familyId/todos").mapValues { order(it.value) }
                orders.takeIf { it.getValue("cherry") < it.getValue("banana") && it.getValue("banana") < it.getValue("apple") }
            }
            assertEquals("出ていない TODO は書き換えない", 0.25, moved.getValue("math"), 0.0)
            assertEquals("完了済は動かせない", listOf(20.0, 11.0), listOf(moved["paid"], moved["washed"]))
            openTab(s(R.string.target_mine))
            compose.waitUntil(5_000) { exists(row("Math")) }
            assertTrue(top("Cherry") < top("Banana") && top("Banana") < top("Apple"))

            compose.onNode(sortButton()).performClick()
            compose.onNodeWithText(s(R.string.sort_title_asc)).performClick()
            awaitOrder("Star", "Apple", "Banana", "Cherry")
            val before = Backend.list("families/$familyId/todos").mapValues { order(it.value) }
            dragRow("Cherry", rows = -2f)
            awaitOrder("Star", "Apple", "Banana", "Cherry")
            // 動かせない理由を出し、そこから手動順に戻せる
            compose.waitUntil(5_000) { exists(hasText(s(R.string.reorder_needs_manual))) }
            // 案内が出ているあいだに別のタブへ移っても、長押ししたタブが手動順になる
            openTab(defaultCategoryName(familyId))
            compose.waitUntil(5_000) { absent(row("Math")) }
            compose.onNodeWithText(s(R.string.switch_to_manual)).performClick()
            openTab(s(R.string.target_mine))
            awaitOrder("Star", "Cherry", "Banana", "Math", "Apple")
            assertEquals("手動順でなければ動かせない", before, Backend.list("families/$familyId/todos").mapValues { order(it.value) })

            // 同じ行を続けて動かしても、前の並べ替えのあとの並びをもとに動く
            dragRow("Apple", rows = -1f)
            awaitOrder("Star", "Cherry", "Banana", "Apple", "Math")
            dragRow("Apple", rows = 1f)
            awaitOrder("Star", "Cherry", "Banana", "Math", "Apple")
            Backend.await(what = "続けて動かした順番の保存") {
                val orders = Backend.list("families/$familyId/todos").mapValues { order(it.value) }
                orders.takeIf { it.getValue("banana") < it.getValue("math") && it.getValue("math") < it.getValue("apple") }
            }
        }
    }

    /** 期限切れは期限日の古い順に自動で並び、動かせない（設計書4章・7章）。長押しすると理由を出す */
    @Test
    fun overdueTodosAreOldestFirstAndCannotBeDragged() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = defaultCategoryId(familyId)
            val papa = addFamilyMember("パパ")
            val today = LocalDate.now()
            Backend.addTodoAs(papa, familyId, categoryId, "recent", "Recent", dueDate = today.minusDays(2).toString(), order = 0.0)
            Backend.addTodoAs(papa, familyId, categoryId, "oldest", "Oldest", dueDate = today.minusDays(9).toString(), order = 1.0)
            Backend.addTodoAs(papa, familyId, categoryId, "apple", "Apple", order = 2.0)
            Backend.addTodoAs(papa, familyId, categoryId, "banana", "Banana", order = 3.0)
            refresh(untilShown = "Banana")
            awaitOrder("Oldest", "Recent", "Apple", "Banana")

            dragRow("Oldest", rows = 1f)
            compose.waitUntil(5_000) { exists(hasText(s(R.string.overdue_sorted_by_date))) }
            awaitOrder("Oldest", "Recent", "Apple", "Banana")

            // 書き込みは順に送られるので、次の並べ替えが届いたあとにサーバーで確かめる
            dragRow("Banana", rows = -1f)
            awaitOrder("Oldest", "Recent", "Banana", "Apple")
            val orders = Backend.await(what = "順番の保存") {
                val orders = Backend.list("families/$familyId/todos").mapValues { order(it.value) }
                orders.takeIf { it.getValue("banana") < it.getValue("apple") }
            }
            assertEquals("期限切れは動かせない", listOf(1.0, 0.0), listOf(orders["oldest"], orders["recent"]))
        }
    }

    private fun awaitOrder(vararg titles: String, timeoutMs: Long = 10_000) {
        fun shown() = titles.sortedBy { app.top(it) }
        runCatching { compose.waitUntil(timeoutMs) { shown() == titles.toList() } }
        assertEquals(titles.toList(), shown())
    }

    private fun bounds(m: SemanticsMatcher) = compose.onNode(m).fetchSemanticsNode().boundsInRoot

    private fun order(doc: Map<String, Any?>): Double = (doc["order"] as Number).toDouble()
}

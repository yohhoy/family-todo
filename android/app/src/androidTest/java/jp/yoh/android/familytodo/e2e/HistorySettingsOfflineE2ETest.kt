package jp.yoh.android.familytodo.e2e

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.ui.AppViewModel
import jp.yoh.android.familytodo.ui.formatDue
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        app.goOnline()
    }

    /**
     * 更新ボタンで、家族が完了したものが履歴に加わる。削除したものは、完了していても出ない。
     * 行には完了した日付、期限日、割当者、重要を出し、長い題名は2行で省略する（設計書3章・4章・6章）。
     * オフラインでは読み直せないことを伝え、前の内容を残す
     */
    @Test
    fun refreshingHistoryShowsWhatTheFamilyCompleted() {
        with(app) {
            val familyId = signInAndCreateFamily(nickname = "ママ")
            val categoryId = defaultCategoryId(familyId)
            val papa = addFamilyMember("Papa")
            Backend.addTodoAs(papa, familyId, categoryId, "old", "Wash car", done = true)
            openMenuItem(R.string.history)
            compose.waitUntil(15_000) { exists(hasText("Wash car")) }
            assertFalse("重要でない行の☆は読み上げない", exists(hasContentDescription(s(R.string.important))))

            val today = LocalDate.now()
            val due = today.plusDays(40)
            val long = "長い題名".repeat(12)
            Backend.addTodoAs(
                papa, familyId, categoryId, "new", long,
                important = true, dueDate = due.toString(), assigneeUid = papa.uid, done = true,
            )
            Backend.addTodoAs(papa, familyId, categoryId, "gone", "Old task", done = true)
            Backend.markDeletedAs(papa, familyId, "gone")
            tapRefresh()
            compose.waitUntil(15_000) { exists(hasText(long)) }
            assertFalse("削除したもの", exists(hasText("Old task")))
            val doneDay = s(R.string.history_done_at, formatDue(today.toString(), today, relative = true))
            assertTrue("完了した日付", exists(hasText(doneDay, substring = true)))
            assertTrue("前からあるものも残る", exists(hasText("Wash car")))
            assertTrue("期限日", exists(hasText(formatDue(due.toString(), today, relative = true))))
            assertTrue("割当者", exists(hasText("P")))
            assertTrue("重要", exists(hasContentDescription(s(R.string.important))))
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(long).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals("題名の行数", 2, layouts.single().lineCount)
            assertTrue("題名の省略", layouts.single().isLineEllipsized(1))

            goOffline()
            tapRefresh()
            compose.waitUntil(15_000) { exists(hasText(s(R.string.offline_cannot_refresh))) }
            assertTrue("前の内容", exists(hasText(long)) && exists(hasText("Wash car")))
        }
    }

    /** ニックネームの変更は家族のドキュメントに書かれ、猶予期間を0秒にすると完了がすぐ移る。日付の表示の切り替えは端末に保存する（設計書3章・6章） */
    @Test
    fun nicknameAndGraceSettings() {
        with(app) {
            val familyId = signInAndCreateFamily(nickname = "ママ")
            val uid = uid()
            openSettings()
            compose.onNodeWithText(s(R.string.advanced)).performScrollTo().performClick()

            compose.onNode(hasText(s(R.string.nickname)) and hasSetTextAction()).performTextReplacement("おかあさん")
            compose.onNodeWithText(s(R.string.save)).performClick()
            Backend.await(what = "ニックネームの保存") {
                @Suppress("UNCHECKED_CAST")
                (Backend.get("families/$familyId")?.get("memberNames") as Map<String, Any?>?)?.takeIf { it[uid] == "おかあさん" }
            }

            setSlider(s(R.string.grace_seconds, Limits.MAX_GRACE_SECONDS), 0f)
            compose.waitUntil(5_000) { exists(hasText(s(R.string.grace_seconds, 0))) }
            compose.waitUntil(5_000) { runBlocking { context.graph.store.current().settings.graceSeconds } == 0 }

            compose.onNodeWithText(s(R.string.relative_days)).performScrollTo().performClick()
            compose.waitUntil(5_000) { runBlocking { !context.graph.store.current().settings.relativeDays } }

            compose.onNodeWithContentDescription(s(R.string.back)).performClick()
            addTodo("A")
            addTodo("B")
            assertTrue(top("B") < top("A"))
            compose.onNode(button(R.string.mark_done, "B")).performClick()
            // 猶予期間が無いので、待たずに完了済の位置（下）へ移る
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
            runBlocking { context.graph.repo.setGraceSeconds(0) } // 猶予期間は確かめないので、送信後の突き合わせを待たせない
            addTodo("Milk")
            val milkId = Backend.await(what = "Milk の保存") { todoId(familyId, "Milk") }
            val code = Backend.worker("/invite", appUser(), JSONObject()).getString("code")
            val papa = Backend.signUp("papa@example.com")
            Backend.worker("/join", papa, JSONObject().put("code", code).put("nickname", "パパ"))

            goOffline()

            compose.onNodeWithContentDescription(s(R.string.refresh)).performClick()
            // 実行中の取得が終わるまで待たされることがある
            compose.waitUntil(30_000) { exists(hasText(s(R.string.offline_cannot_refresh))) }

            addTodo("Bread")
            compose.onNode(button(R.string.important_off, "Milk")).performClick()
            compose.waitUntil(5_000) { exists(button(R.string.important_on, "Milk")) }
            assertNull("オフラインの間はサーバーに届かない", todoId(familyId, "Bread"))
            Backend.markDeletedAs(papa, familyId, milkId)

            // つながったら送られ、削除済みの TODO への操作は端末から消える
            val toasts = collectToasts()
            goOnline()
            Backend.await(timeoutMs = 30_000, what = "Bread の送信") { todoId(familyId, "Bread") }
            compose.waitUntil(40_000) { !exists(row("Milk")) }
            assertTrue(exists(row("Bread")))
            assertEquals(true, Backend.get("families/$familyId/todos/$milkId")?.get("deleted"))
            compose.waitUntil(5_000) { s(R.string.save_failed) in toasts }
        }
    }

    /** オフラインの間に家族が削除したカテゴリの名前を変えていたら、「保存できませんでした」を出して取り除く（設計書8章・11章） */
    @Test
    fun renamingACategoryDeletedMeanwhileIsReported() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val defaultId = defaultCategoryId(familyId)
            val papa = addFamilyMember("パパ")
            runBlocking { context.graph.repo.setGraceSeconds(0) } // 猶予期間は確かめないので、送信後の突き合わせを待たせない
            Backend.addCategoryAs(papa, familyId, "school", "School", order = 0.5)
            tapRefresh()
            compose.waitUntil(30_000) { exists(tab("School")) }

            goOffline()
            openSettings()
            buttonBeside(R.string.category_rename, "School").performClick()
            compose.waitUntil(5_000) { exists(hasSetTextAction()) }
            compose.onNode(hasSetTextAction()).performTextReplacement("Music")
            compose.onNodeWithText(s(R.string.ok)).performClick()
            compose.waitUntil(5_000) { exists(hasText("Music")) }
            Backend.worker(
                "/categories/delete", papa,
                JSONObject().put("categoryId", "school").put("moveToCategoryId", defaultId),
            )

            val toasts = collectToasts()
            goOnline()
            compose.waitUntil(60_000) { s(R.string.save_failed) in toasts }
            compose.waitUntil(5_000) { !exists(hasText("Music")) && !exists(hasText("School")) }
            assertEquals(null, Backend.get("families/$familyId/categories/school"))
        }
    }

    /** 前の日に完了した TODO は一覧から消えて履歴に残り、履歴でチェックを外すと一覧に戻る（設計書6章） */
    @Test
    fun todosCompletedYesterdayMoveToHistory() {
        with(app) {
            val familyId = signInAndCreateFamily()
            runBlocking { context.graph.repo.setGraceSeconds(0) }
            for (title in listOf("Wash car", "Buy milk")) {
                addTodo(title)
                compose.onNode(button(R.string.mark_done, title)).performClick()
                compose.waitUntil(5_000) { exists(button(R.string.mark_undone, title)) }
            }
            val id = Backend.await(what = "完了の保存") {
                Backend.list("families/$familyId/todos").entries.firstOrNull { it.value["title"] == "Wash car" && it.value["doneAt"] != null }?.key
            }
            compose.waitUntil(30_000) { runBlocking { context.graph.store.current().pending.isEmpty() } }

            // 日付が変わるのを待つ代わりに、完了した時刻を1日前にずらす（端末内とサーバーの両方）
            val yesterday = Instant.now().minus(Duration.ofDays(1))
            Backend.setDoneAt(familyId, id, yesterday)
            runBlocking {
                context.graph.store.update { st ->
                    st.copy(todos = st.todos + (id to st.todos.getValue(id).copy(doneAt = yesterday.toEpochMilli())))
                }
            }
            compose.waitUntil(5_000) { !exists(row("Wash car")) }
            assertTrue("今日の完了は残る", exists(row("Buy milk")))

            runBlocking { context.graph.repo.setGraceSeconds(Limits.MAX_GRACE_SECONDS) }
            openMenuItem(R.string.history)
            compose.waitUntil(15_000) { exists(hasText("Wash car")) && exists(hasText("Buy milk")) }

            // 猶予期間のうちに付け直せば、画面を離れても元の完了のまま
            val before = Backend.get("families/$familyId/todos/$id")
            buttonBeside(R.string.mark_undone, "Wash car").performClick()
            buttonBeside(R.string.mark_done, "Wash car").performClick()
            compose.onNodeWithContentDescription(s(R.string.back)).performClick()
            compose.waitUntil(5_000) { exists(row("Buy milk")) }
            assertTrue("付け直した TODO は一覧に戻らない", !exists(row("Wash car")))
            assertEquals(before, Backend.get("families/$familyId/todos/$id"))

            // 外したまま画面を離れると、猶予期間を待たずに未完了に戻る
            openMenuItem(R.string.history)
            buttonBeside(R.string.mark_undone, "Wash car").performClick()
            compose.onNodeWithContentDescription(s(R.string.back)).performClick()
            compose.waitUntil(5_000) { exists(button(R.string.mark_done, "Wash car")) }
            Backend.await(what = "完了の取り消し") {
                Backend.get("families/$familyId/todos/$id")?.takeIf { it["done"] == false && it["doneAt"] == null }
            }
        }
    }

    /** 端末内に無い、前の日に完了した TODO も、履歴の行から編集シートを開いて、編集、取り消し、削除ができる（設計書6章） */
    @Test
    fun editingFromHistory() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = defaultCategoryId(familyId)
            for ((id, title) in listOf("car" to "Wash car", "milk" to "Buy milk")) {
                Backend.addTodoAs(appUser(), familyId, categoryId, id, title, done = true)
                Backend.setDoneAt(familyId, id, Instant.now().minus(Duration.ofDays(1)))
            }
            fun saved(id: String) = Backend.get("families/$familyId/todos/$id")!!
            fun openSheet(title: String) {
                compose.onNode(row(title)).performClick()
                compose.waitUntil(5_000) { exists(hasText(s(R.string.delete))) }
            }
            val doneAt = saved("car")["doneAt"]
            openMenuItem(R.string.history)
            compose.waitUntil(15_000) { exists(row("Wash car")) && exists(row("Buy milk")) }
            assertTrue("端末内には無い", runBlocking { context.graph.store.current().todos.isEmpty() })

            // 猶予期間の途中の行は開かない
            buttonBeside(R.string.mark_undone, "Buy milk").performClick()
            compose.onNode(row("Buy milk")).performClick()
            compose.waitForIdle()
            assertFalse("途中の行のシート", exists(hasText(s(R.string.delete))))
            buttonBeside(R.string.mark_done, "Buy milk").performClick()

            // 完了のまま直すと、行の題名が変わり、完了の時刻は変わらない
            openSheet("Wash car")
            compose.onNode(hasText(s(R.string.title_hint)) and hasSetTextAction()).performTextReplacement("Wax car")
            compose.onNode(hasText(s(R.string.note_hint)) and hasSetTextAction()).performTextInput("by noon")
            closeSheet()
            compose.waitUntil(5_000) { exists(row("Wax car")) && !exists(row("Wash car")) }
            val edited = Backend.await(what = "編集の保存") { saved("car").takeIf { it["title"] == "Wax car" && it["note"] == "by noon" } }
            assertEquals(true, edited["done"])
            assertEquals(doneAt, edited["doneAt"])

            // 削除すると、履歴から消える
            openSheet("Buy milk")
            compose.onNodeWithText(s(R.string.delete)).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.delete_confirm))) }
            compose.onAllNodesWithText(s(R.string.delete)).onLast().performClick()
            compose.waitUntil(5_000) { !exists(row("Buy milk")) }
            Backend.await(what = "削除の印") { saved("milk").takeIf { it["deleted"] == true } }

            // チェックを外して閉じると、猶予期間を待たずに履歴から消え、一覧に戻る
            openSheet("Wax car")
            compose.onNode(sheetCheckbox(R.string.mark_undone)).performClick()
            closeSheet()
            compose.waitUntil(5_000) { !exists(row("Wax car")) }
            Backend.await(what = "完了の取り消し") { saved("car").takeIf { it["done"] == false && it["doneAt"] == null } }
            compose.onNodeWithContentDescription(s(R.string.back)).performClick()
            compose.waitUntil(5_000) { exists(button(R.string.mark_done, "Wax car")) }
        }
    }

    /** 履歴は20件ずつ読み、末尾まで送ると続きが出る。完了の新しい順（設計書3章） */
    @Test
    fun historyLoadsMorePages() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = defaultCategoryId(familyId)
            val me = appUser()
            val count = AppViewModel.HISTORY_PAGE * 2 + 1
            for (i in 1..count) Backend.addTodoAs(me, familyId, categoryId, "done$i", "Done #$i.", done = true)

            openMenuItem(R.string.history)
            for (i in 0 until count) {
                // 続きは末尾まで来てから読むので、出るまで待つ
                compose.waitUntil(15_000) {
                    runCatching { compose.onNode(hasScrollToIndexAction()).performScrollToIndex(i) }.isSuccess &&
                        exists(hasText("Done #${count - i}."))
                }
            }
            compose.waitUntil(15_000) { !exists(hasText(s(R.string.history_more))) }
        }
    }

    private fun todoId(familyId: String, title: String): String? =
        Backend.list("families/$familyId/todos").entries.firstOrNull { it.value["title"] == title }?.key
}

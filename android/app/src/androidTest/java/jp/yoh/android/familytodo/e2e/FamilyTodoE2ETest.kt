package jp.yoh.android.familytodo.e2e

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.graph
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 手元の Firebase エミュレータと Worker を相手にした E2E テスト。
 * 実行方法は scripts/e2e.sh（エミュレータと Worker の起動、adb reverse、ビルドの指定をまとめて行う）。
 * テストごとにアプリのデータとエミュレータの中身を消してから始める。
 */
@RunWith(AndroidJUnit4::class)
class FamilyTodoE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)

    @Before
    fun setUp() {
        // エミュレータ向けのビルド（-Pfamilytodo.useFirebaseEmulators=true）でだけ動かす
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    /** 編集シートを開いている間に届いた家族の変更は、閉じても元に戻らない（設計書8章・11章） */
    @Test
    fun closingTheSheetKeepsFamilyChangesMadeMeanwhile() {
        with(app) {
            val familyId = signInAndCreateFamily()
            addTodo("Buy milk")
            val id = Backend.await(what = "Buy milk の保存") {
                Backend.list("families/$familyId/todos").entries.firstOrNull { it.value["title"] == "Buy milk" }?.key
            }
            compose.onNode(row("Buy milk")).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.note_hint)) and hasSetTextAction()) }
            compose.onNode(hasText(s(R.string.note_hint)) and hasSetTextAction()).performTextInput("2 bottles")

            Backend.markImportantAs(appUser(), familyId, id)
            runBlocking { context.graph.sync.sync() }
            assertTrue(runBlocking { context.graph.store.current().todos.getValue(id).important })

            closeSheet()
            val saved = Backend.await(what = "メモの保存") { todoByTitle(familyId, "Buy milk")?.takeIf { it["note"] == "2 bottles" } }
            assertEquals(true, saved["important"])
        }
    }

    /** 編集シートを閉じずにホームへ戻っても、変更は保存される（設計書3章） */
    @Test
    fun leavingTheSheetSavesTheEdit() {
        with(app) {
            val familyId = signInAndCreateFamily()
            addTodo("Buy milk")
            compose.onNode(row("Buy milk")).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.note_hint)) and hasSetTextAction()) }
            compose.onNode(hasText(s(R.string.note_hint)) and hasSetTextAction()).performTextInput("2 bottles")
            device.pressHome()
            Backend.await(what = "メモの保存") { todoByTitle(familyId, "Buy milk")?.takeIf { it["note"] == "2 bottles" } }
        }
    }

    /** TODO の追加、完了と重要（猶予期間、サーバーへの書き込み）、編集、削除 */
    @Test
    fun todoLifecycle() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val uid = uid()
            addTodo("Buy milk")
            addTodo("Wash car")
            // 新しい TODO はグループの先頭に入る
            assertTrue(top("Wash car") < top("Buy milk"))

            // 完了にしても猶予期間のあいだはその場に残り、過ぎると完了済みの位置（下）へ移る
            compose.onNode(button(R.string.mark_done, "Wash car")).performClick()
            compose.waitUntil(5_000) { exists(button(R.string.mark_undone, "Wash car")) }
            assertTrue(top("Wash car") < top("Buy milk"))
            compose.waitUntil(15_000) { top("Wash car") > top("Buy milk") }
            // サーバーには、完了者と完了時刻が書かれている
            Backend.await(what = "完了の書き込み") {
                todoByTitle(familyId, "Wash car")?.takeIf { it["done"] == true && it["doneBy"] == uid && it["doneAt"] != null }
            }

            // 重要も、猶予期間のあいだはその場に残り、サーバーに書かれる
            addTodo("Pay rent")
            assertTrue(top("Pay rent") < top("Buy milk"))
            compose.onNode(button(R.string.important_off, "Buy milk")).performClick()
            compose.waitUntil(5_000) { exists(button(R.string.important_on, "Buy milk")) }
            assertTrue(top("Pay rent") < top("Buy milk"))
            compose.waitUntil(15_000) { top("Buy milk") < top("Pay rent") }
            Backend.await(what = "重要の書き込み") { todoByTitle(familyId, "Buy milk")?.takeIf { it["important"] == true } }

            // 編集シートは閉じたときに保存する
            compose.onNode(row("Buy milk")).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.note_hint)) and hasSetTextAction()) }
            compose.onNode(hasText(s(R.string.note_hint)) and hasSetTextAction()).performTextInput("2 bottles")
            closeSheet()
            Backend.await(what = "メモの保存") { todoByTitle(familyId, "Buy milk")?.takeIf { it["note"] == "2 bottles" } }

            // 削除は確認してから行い、サーバーには削除の印を付ける
            compose.onNode(row("Wash car")).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.delete))) }
            compose.onNodeWithText(s(R.string.delete)).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.delete_confirm))) }
            compose.onAllNodesWithText(s(R.string.delete)).onLast().performClick()
            compose.waitUntil(5_000) { !exists(row("Wash car")) }
            Backend.await(what = "削除の印") { todoByTitle(familyId, "Wash car")?.takeIf { it["deleted"] == true } }
        }
    }

    /** 招待コードで参加した家族の変更が、更新ボタンで一覧に出る */
    @Test
    fun familyMemberJoinsAndTheirChangesArrive() {
        with(app) {
            val familyId = signInAndCreateFamily()

            openSettings()
            compose.onNodeWithText(s(R.string.advanced)).performClick()
            compose.onNodeWithText(s(R.string.invite)).performClick()
            val code = textAfter(s(R.string.invite_code, ""))

            val papa = Backend.signUp("papa@example.com")
            val joined = Backend.worker("/join", papa, JSONObject().put("code", code).put("nickname", "パパ"))
            assertEquals(familyId, joined.getString("familyId"))
            val categoryId = Backend.list("families/$familyId/categories").keys.first()
            Backend.addTodoAs(papa, familyId, categoryId, "papaTodo1", "Sign permission slip")

            device.pressBack()
            refresh(untilShown = "Sign permission slip")

            // 新しいメンバーは割当者の候補に出る
            compose.onNode(row("Sign permission slip")).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.assignee_none))) }
            compose.onNodeWithText(s(R.string.assignee_none)).performClick()
            compose.waitUntil(5_000) { exists(hasText("パパ")) }
        }
    }

    /** カテゴリを削除すると、中の TODO は選んだカテゴリへ移る（Worker の /categories/delete） */
    @Test
    fun deletingCategoryMovesItsTodos() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val defaultName = defaultCategoryName(familyId)

            openSettings()
            compose.onNodeWithText(s(R.string.category_add)).performClick()
            compose.waitUntil(5_000) { exists(hasSetTextAction()) }
            compose.onNode(hasSetTextAction()).performTextInput("School")
            compose.onNodeWithText(s(R.string.ok)).performClick()
            compose.waitUntil(5_000) { exists(hasText("School")) }
            device.pressBack()

            addTodo("Notebook")
            compose.onNode(row("Notebook")).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.delete))) }
            // シートのカテゴリのチップ（一覧のタブと行にも同じ名前があるので、最後に描かれたもの）
            compose.onAllNodesWithText(defaultName).onLast().performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("School").fetchSemanticsNodes().size >= 2 }
            compose.onAllNodesWithText("School").onLast().performClick()
            closeSheet()
            val schoolId = Backend.await(what = "カテゴリの変更") {
                todoByTitle(familyId, "Notebook")?.get("categoryId")?.takeIf { id ->
                    Backend.get("families/$familyId/categories/$id")?.get("name") == "School"
                } as String?
            }

            openSettings()
            compose.waitUntil(5_000) { exists(hasText("School")) }
            categoryDeleteButton("School").performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.category_delete_title, "School"))) }
            // 移動先の初期値は残りのカテゴリの先頭（既定のカテゴリ）
            compose.onNodeWithText(s(R.string.delete)).performClick()
            compose.waitUntil(15_000) { !exists(hasText("School")) }

            Backend.await(what = "TODO の移動とカテゴリの削除") {
                val todo = todoByTitle(familyId, "Notebook")
                val gone = Backend.get("families/$familyId/categories/$schoolId") == null
                todo?.takeIf { gone && it["categoryId"] != schoolId }
            }
            device.pressBack()
            compose.waitUntil(10_000) { exists(row("Notebook") and hasText(defaultName)) }
        }
    }

    private fun todoByTitle(familyId: String, title: String): Map<String, Any?>? =
        Backend.list("families/$familyId/todos").values.firstOrNull { it["title"] == title }

}

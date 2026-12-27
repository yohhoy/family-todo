package jp.yoh.android.familytodo.e2e

import androidx.annotation.StringRes
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.SortMode
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.graph
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 一覧のタブと並べ方、カテゴリの削除の再開の E2E。実行方法は FamilyTodoE2ETest と同じ */
@RunWith(AndroidJUnit4::class)
class ListHistoryCategoryE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)

    @Before
    fun setUp() {
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    /** タブでの絞り込みと追加の初期値、並べ方のメニュー（設計書4章・6章） */
    @Test
    fun tabsFilterAndSortMenuReorders() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val me = appUser()
            val defaultId = defaultCategoryId(familyId)
            Backend.addCategoryAs(me, familyId, "school", "School", order = 0.5)
            Backend.addTodoAs(me, familyId, defaultId, "b", "Banana", assigneeUid = me.uid, order = 1.0)
            Backend.addTodoAs(me, familyId, "school", "a", "Apple", assigneeUid = me.uid, order = 2.0)
            Backend.addTodoAs(me, familyId, defaultId, "c", "Cherry", assigneeUid = me.uid, order = 3.0)
            Backend.addTodoAs(me, familyId, "school", "d", "Durian", important = true, order = 4.0)
            refresh(untilShown = "Cherry")
            compose.waitUntil(5_000) { shownInOrder() == listOf("Banana", "Cherry") }

            openTab("School")
            compose.waitUntil(5_000) { shownInOrder() == listOf("Durian", "Apple") }
            // 追加の初期値は、開いているタブに合わせる（設計書6章。対象ごとの初期値は LocalStateTest）
            addTodo("Notebook")
            val added = Backend.await(what = "Notebook の保存") {
                Backend.list("families/$familyId/todos").values.firstOrNull { it["title"] == "Notebook" }
            }
            assertEquals(listOf("school", null), listOf(added["categoryId"], added["assigneeUid"]))
            // 「重要」は、担当者のいないものも出す。星を外したあとの猶予期間は OrderingTest
            openTab(s(R.string.target_important))
            compose.waitUntil(5_000) { shownInOrder() == listOf("Durian") }
            openTab(s(R.string.target_mine))
            compose.waitUntil(5_000) { shownInOrder() == listOf("Banana", "Apple", "Cherry") }

            selectSort(R.string.sort_title_asc)
            compose.waitUntil(5_000) { shownInOrder() == listOf("Apple", "Banana", "Cherry") }
            selectSort(R.string.sort_title_desc)
            compose.waitUntil(5_000) { shownInOrder() == listOf("Cherry", "Banana", "Apple") }
            // 端末に保存し、ウィジェットもこの値で並べる。家族共通の順番は変えない
            assertEquals(SortMode.TITLE_DESC, runBlocking { context.graph.store.current().settings.sortMode(ViewTarget.Mine) })
            // 並べ方はタブごとに覚え、ボタンのアイコン（読み上げ）も表示中のタブに合わせて変わる
            assertTrue(exists(sortButton(R.string.sort_title_desc)))
            openTab(defaultCategoryName(familyId))
            compose.waitUntil(5_000) { shownInOrder() == listOf("Banana", "Cherry") && exists(sortButton(R.string.sort_manual)) }
            openTab(s(R.string.target_mine))
            compose.waitUntil(5_000) { shownInOrder() == listOf("Cherry", "Banana", "Apple") && exists(sortButton(R.string.sort_title_desc)) }
            selectSort(R.string.sort_manual)
            compose.waitUntil(5_000) { shownInOrder() == listOf("Banana", "Apple", "Cherry") }
        }
    }

    /** 途中で止まったカテゴリの削除は設定画面から再開でき、最後の1つは削除できない（設計書6章・12章） */
    @Test
    fun stuckCategoryDeletionResumesAndTheLastCategoryStays() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val defaultName = defaultCategoryName(familyId)
            val defaultId = defaultCategoryId(familyId)
            val me = appUser()
            Backend.addCategoryAs(me, familyId, "school", "School", order = 0.5)
            Backend.addTodoAs(me, familyId, "school", "note", "Notebook")
            // 最後の1つを確かめるため、初めから入っているほかのカテゴリは先に消しておく
            for (id in Backend.list("families/$familyId/categories").keys - setOf(defaultId, "school")) {
                Backend.worker("/categories/delete", me, JSONObject().put("categoryId", id).put("moveToCategoryId", defaultId))
            }
            tapRefresh()
            openTab("School")
            compose.waitUntil(5_000) { exists(row("Notebook")) }
            // 一度取得したあとに削除が途中で止まっても、次の取得で気づける
            Backend.markCategoryDeleting(familyId, "school")
            tapRefresh()
            // 削除中のカテゴリはタブに出さない。開いていたら「自分の担当」に戻る
            compose.waitUntil(30_000) { absent(tab("School")) }
            assertTrue(exists(tab(s(R.string.target_mine)) and isSelected()))

            openSettings()
            compose.onNodeWithText(s(R.string.category_resume_delete)).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.category_delete_title, "School"))) }
            compose.onNodeWithText(s(R.string.delete)).performClick()
            Backend.await(what = "削除の再開") {
                Backend.get("families/$familyId/todos/note")?.takeIf {
                    it["categoryId"] == defaultId && Backend.get("families/$familyId/categories/school") == null
                }
            }
            compose.waitUntil(15_000) { absent(hasText("School")) }

            // 残り1つは、削除ボタンを押しても移動先を選ぶダイアログに進まない
            // 前の削除の処理（取得を含む）が終わるまでボタンは押せないので、押せるまで待つ
            compose.waitUntil(30_000) { exists(hasContentDescription(s(R.string.delete)) and isEnabled()) }
            categoryDeleteButton(defaultName).performClick()
            compose.waitForIdle()
            assertTrue(absent(hasText(s(R.string.category_delete_title, defaultName))))
            assertTrue(exists(hasText(defaultName)))
            assertNotNull(Backend.get("families/$familyId/categories/$defaultId"))
        }
    }

    private fun shownInOrder(): List<String> =
        listOf("Apple", "Banana", "Cherry", "Durian").filter { app.exists(app.row(it)) }.sortedBy { app.top(it) }

    private fun selectSort(@StringRes item: Int) {
        compose.onNode(app.sortButton()).performClick()
        compose.waitUntil(5_000) { app.exists(hasText(app.s(item))) }
        compose.onNodeWithText(app.s(item)).performClick()
        compose.waitUntil(5_000) { !app.exists(hasText(app.s(item))) }
    }
}

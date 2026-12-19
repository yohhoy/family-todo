package jp.yoh.android.familytodo.screenshots

import android.graphics.Bitmap
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.services.storage.TestStorage
import java.time.LocalDate
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.e2e.AppDriver
import jp.yoh.android.familytodo.e2e.Backend
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 人が目視で確かめるためのスクリーンショットを、主な画面について順に撮る（テストではない）。
 * scripts/screenshots.sh から、引数 screenshots=true を付けたときだけ動く。ふだんの E2E では飛ばす。
 * 画像はテスト用ストレージの screenshots/ に保存し、Gradle が PC 側へ回収する。
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotTour {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)
    private val storage = TestStorage()

    @Before
    fun setUp() {
        val requested = InstrumentationRegistry.getArguments().getString("screenshots") == "true"
        assumeTrue("scripts/screenshots.sh から動かす", BuildConfig.USE_FIREBASE_EMULATORS && requested)
        Backend.reset()
        app.device.executeShellCommand("cmd uimode night no")
    }

    @Test
    fun tour() {
        with(app) {
            val familyId = signInAndCreateFamily(onLogin = { shot("01_login") }, onSetup = { shot("02_setup") })
            seedFamily(familyId)
            refresh(untilShown = MILK)
            shot("03_list_all")

            // 完了は猶予期間のあいだその場に残り、過ぎると下の完了済みへ移る
            compose.onNode(button(R.string.mark_done, PAPER)).performClick()
            compose.waitUntil(5_000) { exists(button(R.string.mark_undone, PAPER)) }
            shot("04_list_grace")
            compose.waitUntil(15_000) { top(PAPER) > top(GARBAGE) } // 未完了の最後の行より下
            shot("05_list_done_moved")

            compose.onNode(tab(s(R.string.target_mine))).performClick()
            compose.waitUntil(5_000) { !exists(row(PAPER)) }
            shot("06_tab_mine")
            compose.onNode(tab(SCHOOL)).performClick()
            compose.waitUntil(5_000) { exists(row(GYM)) && !exists(row(MILK)) }
            shot("07_tab_category")
            compose.onNode(tab(s(R.string.target_all))).performClick()
            compose.waitUntil(5_000) { exists(row(MILK)) }

            compose.onNodeWithContentDescription(s(R.string.sort)).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.sort_title_asc))) }
            shot("08_sort_menu")
            device.pressBack()

            compose.onNodeWithContentDescription(s(R.string.add)).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.title_hint))) }
            shot("09_add_sheet")
            repeat(3) { if (exists(hasText(s(R.string.title_hint)))) device.pressBack().also { compose.waitForIdle() } }

            compose.onNode(row(MILK)).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.delete))) }
            shot("10_edit_sheet")
            closeSheet()

            openMenuItem(R.string.history)
            compose.waitUntil(15_000) { exists(hasText(BATTERY)) && exists(hasText(PAPER)) }
            shot("11_history")
            device.pressBack()

            openSettings()
            shot("12_settings")
            compose.onNodeWithText(s(R.string.advanced)).performClick()
            compose.onNodeWithText(s(R.string.invite)).performClick()
            textAfter(s(R.string.invite_code, ""))
            shot("13_settings_advanced")
            categoryDeleteButton(SCHOOL).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.category_delete_title, SCHOOL))) }
            shot("14_category_delete")
            compose.onNodeWithText(s(R.string.cancel)).performClick()
            compose.waitUntil(5_000) { !exists(hasText(s(R.string.category_delete_title, SCHOOL))) }
            compose.onNodeWithContentDescription(s(R.string.back)).performClick()

            compose.waitUntil(5_000) { exists(row(MILK)) }
            device.executeShellCommand("cmd uimode night yes")
            compose.waitUntil(5_000) { exists(row(MILK)) }
            Thread.sleep(1_000) // 配色の切り替えが描き終わるまで
            shot("15_list_dark")
            device.executeShellCommand("cmd uimode night no")
        }
    }

    /**
     * パパが参加し、いろいろな状態の TODO を登録する。
     * 期限切れ・今日・先の期限、重要、担当者あり、完了済みを含める
     */
    private fun seedFamily(familyId: String) {
        val mama = app.appUser()
        val code = Backend.worker("/invite", mama, JSONObject()).getString("code")
        val papa = Backend.signUp("papa@example.com")
        Backend.worker("/join", papa, JSONObject().put("code", code).put("nickname", "パパ"))
        val default = Backend.list("families/$familyId/categories").keys.first()
        Backend.addCategoryAs(papa, familyId, "shop", SHOP, order = 1.0)
        Backend.addCategoryAs(papa, familyId, "school", SCHOOL, order = 2.0)

        val today = LocalDate.now()
        fun add(id: String, title: String, category: String, order: Double, block: Todo.() -> Unit = {}) {
            val t = Todo().apply(block)
            Backend.addTodoAs(
                papa, familyId, category, id, title,
                important = t.important, dueDate = t.due?.toString(), assigneeUid = t.assignee, done = t.done, order = order,
            )
        }
        add("t1", MILK, "shop", 1.0) { due = today; assignee = mama.uid }
        add("t2", SHOES, "school", 2.0) { due = today.minusDays(1) }
        add("t3", GYM, "school", 3.0) { important = true; assignee = mama.uid }
        add("t4", PAPER, "shop", 4.0)
        add("t5", PRINT, "school", 5.0) { due = today.plusDays(3); assignee = papa.uid }
        add("t6", GARBAGE, default, 6.0) { due = today.plusDays(7) }
        add("t7", BATTERY, "shop", 7.0) { done = true }
    }

    private class Todo(
        var important: Boolean = false,
        var due: LocalDate? = null,
        var assignee: String? = null,
        var done: Boolean = false,
    )

    private fun shot(name: String) {
        compose.waitForIdle()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            ?: error("スクリーンショットを撮れません: $name")
        storage.openOutputFile("screenshots/$name.png").use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        const val SHOP = "買い物"
        const val SCHOOL = "学校"
        const val MILK = "牛乳を買う"
        const val SHOES = "上履きを洗う"
        const val GYM = "体操服を持たせる"
        const val PAPER = "トイレットペーパー"
        const val PRINT = "プリントに記名"
        const val GARBAGE = "粗大ごみの申し込み"
        const val BATTERY = "電池を買う"
    }
}

package jp.yoh.android.familytodo.screenshots

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import androidx.annotation.ColorInt
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.services.storage.TestStorage
import androidx.test.uiautomator.By
import java.time.LocalDate
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.e2e.AppDriver
import jp.yoh.android.familytodo.e2e.Backend
import jp.yoh.android.familytodo.e2e.WidgetPlace
import jp.yoh.android.familytodo.graph
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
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
    private val widgets = WidgetPlace(compose, app)
    private val storage = TestStorage()

    @Before
    fun setUp() {
        val requested = InstrumentationRegistry.getArguments().getString("screenshots") == "true"
        assumeTrue("scripts/screenshots.sh から動かす", BuildConfig.USE_FIREBASE_EMULATORS && requested)
        Backend.reset()
        app.device.executeShellCommand("cmd uimode night no")
    }

    @After
    fun tearDown() {
        if (!BuildConfig.USE_FIREBASE_EMULATORS) return
        widgets.removeAll()
        app.device.executeShellCommand("cmd uimode night no")
    }

    @Test
    fun tour() {
        with(app) {
            val familyId = signInAndCreateFamily(onLogin = { shot("01_login") }, onSetup = { shot("02_setup") })
            seedFamily(familyId)
            openTab(s(R.string.target_mine))
            refresh(untilShown = MILK)
            shot("03_tab_mine")
            openTab(s(R.string.target_important))
            compose.waitUntil(5_000) { exists(row(GYM)) && absent(row(MILK)) }
            shot("04_tab_important")
            openTab(SHOP)
            compose.waitUntil(5_000) { exists(row(PAPER)) }
            shot("05_tab_category")

            // 完了は猶予期間のあいだその場に残り、過ぎると下の完了済へ移る
            compose.onNode(button(R.string.mark_done, PAPER)).performClick()
            compose.waitUntil(5_000) { exists(button(R.string.mark_undone, PAPER)) }
            shot("06_list_grace")
            compose.waitUntil(15_000) { top(PAPER) > top(DETERGENT) } // 未完了の最後の行より下
            shot("07_list_done_moved")

            compose.onNode(sortButton()).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.sort_title_asc))) }
            shot("08_sort_menu")
            // ボタンのアイコンは、選んだ並べ方に合わせて変わる
            for ((mode, name) in listOf(
                R.string.sort_title_asc to "08b_sort_title_asc",
                R.string.sort_title_desc to "08c_sort_title_desc",
                R.string.sort_manual to null, // 後の画面のために戻す
            )) {
                if (absent(hasText(s(mode)))) compose.onNode(sortButton()).performClick()
                compose.waitUntil(5_000) { exists(hasText(s(mode))) }
                compose.onNodeWithText(s(mode)).performClick()
                compose.waitUntil(5_000) { exists(sortButton(mode)) && absent(hasText(s(mode))) }
                name?.let { shot(it) }
            }

            compose.onNodeWithContentDescription(s(R.string.add)).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.title_hint))) }
            shot("09_add_sheet")
            repeat(3) { if (exists(hasText(s(R.string.title_hint)))) device.pressBack().also { compose.waitForIdle() } }

            compose.onNode(row(MILK)).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.delete))) }
            shot("10_edit_sheet")
            closeSheet()

            share(subject = "基本のカレーの作り方", text = "https://example.com/recipes/curry")
            compose.waitUntil(15_000) { exists(hasText("基本のカレーの作り方")) }
            shot("22_share_sheet")
            repeat(3) { if (exists(hasText(s(R.string.title_hint)))) device.pressBack().also { compose.waitForIdle() } }

            openMenuItem(R.string.history)
            compose.waitUntil(15_000) { exists(hasText(BATTERY)) && exists(hasText(PAPER)) }
            shot("11_history")
            device.pressBack()

            openSettings()
            shot("12_settings")
            compose.onNodeWithText(s(R.string.advanced)).performScrollTo().performClick()
            compose.onNodeWithText(s(R.string.invite)).performScrollTo().performClick()
            textAfter(s(R.string.invite_code, ""))
            shot("13_settings_advanced")
            // 画面の外にあると、名前と同じ高さのボタンを選べない
            compose.onNodeWithText(SCHOOL).performScrollTo()
            categoryDeleteButton(SCHOOL).performClick()
            compose.waitUntil(5_000) { exists(hasText(s(R.string.category_delete_title, SCHOOL))) }
            shot("14_category_delete")
            compose.onNodeWithText(s(R.string.cancel)).performClick()
            compose.waitUntil(5_000) { absent(hasText(s(R.string.category_delete_title, SCHOOL))) }
            compose.onNodeWithContentDescription(s(R.string.back)).performClick()

            compose.waitUntil(5_000) { exists(row(MILK)) }
            device.executeShellCommand("cmd uimode night yes")
            compose.waitUntil(5_000) { exists(row(MILK)) }
            Thread.sleep(1_000) // 配色の切り替えが描き終わるまで
            shot("15_list_dark")
            device.executeShellCommand("cmd uimode night no")
        }
    }

    /** ウィジェット。ホームアプリの代わりに、テストの中の置き場（WidgetPlace）に出して撮る。背景は壁紙の代わりの単色 */
    @Test
    fun widget() {
        with(app) {
            val familyId = signInAndCreateFamily()
            seedFamily(familyId)
            tapRefresh()
            openTab(SHOP)
            compose.waitUntil(5_000) { exists(row(MILK)) }

            val min = widgets.minSize
            widgets.place(ViewTarget.OfCategory(defaultCategoryId(familyId)), min.width, min.height, background = WALLPAPER)
            widgets.find(By.text(SHAMPOO))
            shotWidget("16_widget_min")

            widgets.resize(WIDE_DP, TALL_DP)
            widgets.find(By.text(BATTERY))
            shotWidget("17_widget_all_rows")
            shotTransparentWidget("20_widget_transparent", Color.BLACK)

            // 置くときに出る選択と同じ画面を、見出しのタップで開く
            widgets.find(By.text(SHOP)).click()
            compose.waitUntil(15_000) { exists(hasText(s(R.string.widget_choose_target))) }
            shotWidget("18_widget_choose_target")
            compose.onNodeWithText(s(R.string.cancel)).performClick()

            // 配色を変えると Activity が作り直されるので、置き直す
            device.executeShellCommand("cmd uimode night yes")
            compose.waitUntil(10_000) {
                var night = false
                compose.activityRule.scenario.onActivity {
                    night = it.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                }
                night
            }
            widgets.place(ViewTarget.OfCategory(defaultCategoryId(familyId)), WIDE_DP, TALL_DP, background = WALLPAPER)
            widgets.find(By.text(BATTERY))
            shotWidget("19_widget_dark")
            shotTransparentWidget("21_widget_transparent_dark", Color.WHITE)
        }
    }

    /** 背景をいちばん透かして撮り、元に戻す。後ろは、文字がいちばん読みにくくなる色にする */
    private fun shotTransparentWidget(name: String, @ColorInt background: Int) {
        val repo = app.context.graph.repo
        runBlocking { repo.setWidgetTransparency(Limits.MAX_WIDGET_TRANSPARENCY) }
        widgets.setBackground(background)
        Thread.sleep(3_000) // ウィジェットに反映されるまで
        shotWidget(name)
        runBlocking { repo.setWidgetTransparency(0) }
        widgets.setBackground(WALLPAPER)
        Thread.sleep(3_000)
    }

    /** ウィジェットは Compose の外で描かれるので、描き終わるまで少し待ってから撮る */
    private fun shotWidget(name: String) {
        app.device.waitForIdle()
        Thread.sleep(1_000)
        shot(name)
    }

    /**
     * パパが参加し、いろいろな状態の TODO を登録する。
     * 期限切れ・今日・先の期限、重要、担当者あり、メモあり、完了済を含める
     */
    private fun seedFamily(familyId: String) {
        val mama = app.appUser()
        val code = Backend.worker("/invite", mama, JSONObject()).getString("code")
        val papa = Backend.signUp("papa@example.com")
        Backend.worker("/join", papa, JSONObject().put("code", code).put("nickname", "パパ"))
        val categories = Backend.list("families/$familyId/categories").entries.associate { it.value["name"] as String to it.key }
        val shop = categories.getValue(SHOP)
        Backend.addCategoryAs(papa, familyId, "school", SCHOOL, order = 3.0)

        val today = LocalDate.now()
        fun add(id: String, title: String, category: String, order: Double, block: Todo.() -> Unit = {}) {
            val t = Todo().apply(block)
            Backend.addTodoAs(
                papa, familyId, category, id, title,
                important = t.important, dueDate = t.due?.toString(), assigneeUid = t.assignee, done = t.done, order = order,
                note = t.note,
            )
        }
        add("t1", MILK, shop, 1.0) { due = today; assignee = mama.uid }
        add("t2", SHOES, "school", 2.0) { due = today.minusDays(1) }
        add("t3", GYM, "school", 3.0) { important = true; assignee = mama.uid; note = "赤白帽も" }
        add("t4", PAPER, shop, 4.0)
        add("t5", PRINT, "school", 5.0) { due = today.plusDays(3); assignee = papa.uid }
        add("t6", GARBAGE, categories.getValue(HOUSEWORK), 6.0) { due = today.plusDays(7) }
        add("t7", BATTERY, shop, 7.0) { done = true }
        add("t8", SHAMPOO, shop, 8.0) { due = today.minusDays(1) }
        add("t9", EGGS, shop, 9.0) { important = true; assignee = papa.uid; note = "10個入り" }
        add("t10", TISSUE, shop, 10.0) { due = today.plusDays(3); assignee = papa.uid }
        add("t11", DETERGENT, shop, 11.0) { due = today.plusDays(7) }
        // 完了済の行で、星、期限日、割当者の印、メモの印も薄くなることを見るため
        add("t12", BREAD, shop, 12.0) { important = true; due = today; assignee = mama.uid; done = true; note = "6枚切り" }
    }

    private class Todo(
        var important: Boolean = false,
        var due: LocalDate? = null,
        var assignee: String? = null,
        var done: Boolean = false,
        var note: String? = null,
    )

    private fun shot(name: String) {
        compose.waitForIdle()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            ?: error("スクリーンショットを撮れません: $name")
        storage.openOutputFile("screenshots/$name.png").use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        val WALLPAPER = Color.rgb(0x7A, 0x93, 0x8C)
        const val WIDE_DP = 360f
        const val TALL_DP = 560f
        const val SHOP = "🛒買物"
        const val HOUSEWORK = "🏠家事"
        const val SCHOOL = "🏫学校"
        const val MILK = "牛乳を買う"
        const val SHOES = "上履きを洗う"
        const val GYM = "体操服を持たせる"
        const val PAPER = "トイレットペーパー"
        const val PRINT = "プリントに記名"
        const val GARBAGE = "粗大ごみの申し込み"
        const val BATTERY = "電池を買う"
        const val SHAMPOO = "シャンプー"
        const val EGGS = "卵"
        const val TISSUE = "ティッシュ"
        const val DETERGENT = "洗濯洗剤"
        const val BREAD = "食パン"
    }
}

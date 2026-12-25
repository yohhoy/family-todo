package jp.yoh.android.familytodo.ui

import android.content.res.Configuration
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.DeviceSettings
import jp.yoh.android.familytodo.data.GraceMark
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.TodoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 一覧の行の色。画面には MainActivity を借り、中身を行だけに差し替える */
@RunWith(AndroidJUnit4::class)
class TodoRowViewTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    /** 重要の星は、ライトとダークで色を変える（設計書7章。ウィジェットと同じ色） */
    @Test
    fun starFollowsTheTheme() {
        assertEquals("ライト", setOf(AppColors.StarLight), starColors(dark = false))
        assertEquals("ダーク", setOf(AppColors.StarDark), starColors(dark = true))
    }

    /** 完了済の行は薄くする（設計書7章）。星の色が、背景と混ざった色になっているかで見る */
    @Test
    fun doneRowIsFaded() {
        for (dark in listOf(false, true)) {
            show(TodoItem(id = "t", categoryId = "c", title = "牛乳", important = true, done = true), dark)
            val pixels = compose.onNodeWithContentDescription(compose.activity.getString(R.string.important_on)).captureToImage().toPixelMap()
            val star = if (dark) AppColors.StarDark else AppColors.StarLight
            val expected = star.copy(alpha = DONE_ALPHA).compositeOver(pixels[0, 0])
            val center = pixels[pixels.width / 2, pixels.height / 2]
            for ((name, e, a) in listOf(
                Triple("赤", expected.red, center.red), Triple("緑", expected.green, center.green), Triple("青", expected.blue, center.blue),
            )) assertEquals("dark=$dark $name", e, a, 0.02f)
        }
    }

    /**
     * 取り消せる間の丸は、押したアイコンの後ろだけに出し、残り時間に合わせて時計回りに欠ける（設計書7章）。
     * 残り半分なら、右半分が欠けて左半分だけが残る。動くのを待たずに済むよう、猶予期間を長くして途中の形を見る
     */
    @Test
    fun undoFillDrainsClockwiseBehindThePressedIcon() {
        val mark = GraceMark(System.currentTimeMillis() + 300_000, sortDone = true, sortImportant = false, sortDoneAt = 0)
        val state = LocalState(settings = DeviceSettings(graceSeconds = 600), grace = mapOf("t" to mark))
        show(TodoItem(id = "t", categoryId = "c", title = "牛乳"), dark = false, state)
        assertEquals("チェックボックス", true to false, filledSides(R.string.mark_done))
        assertEquals("星", false to false, filledSides(R.string.important_off))
    }

    /** アイコンの左と右（アイコンの外側で、丸の内側）が、背景と違う色か */
    private fun filledSides(description: Int): Pair<Boolean, Boolean> {
        val pixels = compose.onNodeWithContentDescription(compose.activity.getString(description)).captureToImage().toPixelMap()
        val dx = (15 * compose.activity.resources.displayMetrics.density).toInt()
        fun filled(x: Int) = pixels[x, pixels.height / 2] != pixels[0, 0]
        return filled(pixels.width / 2 - dx) to filled(pixels.width / 2 + dx)
    }

    /** メモの印は、メモのある行にだけ出す。カテゴリ名の無い行と、完了済の行にも出す（設計書4章・7章） */
    @Test
    fun noteMarkShowsOnlyWithANote() {
        fun marks(note: String, done: Boolean = false): Int {
            show(TodoItem(id = "t", categoryId = "c", title = "牛乳", note = note, done = done), dark = false)
            return compose.onAllNodesWithContentDescription(compose.activity.getString(R.string.has_note), useUnmergedTree = true)
                .fetchSemanticsNodes().size
        }
        assertEquals("メモあり", 1, marks("低脂肪"))
        assertEquals("完了済", 1, marks("低脂肪", done = true))
        assertEquals("メモなし", 0, marks(""))
        assertEquals("空白と改行だけ", 0, marks(" \n"))
    }

    /** 期限切れは赤で出す。今日が期限のものと、完了済は赤にしない（設計書7章） */
    @Test
    fun overdueIsRed() {
        for (dark in listOf(false, true)) {
            assertTrue("期限切れ dark=$dark", isRed(dueColor("2026-12-17", dark = dark)))
            assertFalse("今日 dark=$dark", isRed(dueColor("2026-12-18", dark = dark)))
            assertFalse("明日 dark=$dark", isRed(dueColor("2026-12-19", dark = dark)))
            assertFalse("完了済 dark=$dark", isRed(dueColor("2026-12-17", done = true, dark = dark)))
        }
    }

    /** 行に出ている期限日の文字色 */
    private fun dueColor(due: String, done: Boolean = false, dark: Boolean): Int {
        show(TodoItem(id = "t", categoryId = "c", title = "牛乳", dueDate = due, done = done), dark)
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(formatDue(due, today, relative = true), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().layoutInput.style.color.toArgb()
    }

    /** 描かれた星に含まれる、星用の色 */
    private fun starColors(dark: Boolean): Set<Color> {
        show(TodoItem(id = "t", categoryId = "c", title = "牛乳", important = true), dark)
        val star = compose.onNodeWithContentDescription(compose.activity.getString(R.string.important_on))
        val pixels = star.captureToImage().toPixelMap()
        val found = buildSet {
            for (x in 0 until pixels.width) for (y in 0 until pixels.height) add(pixels[x, y])
        }
        return setOf(AppColors.StarLight, AppColors.StarDark).intersect(found)
    }

    private fun show(todo: TodoItem, dark: Boolean, state: LocalState = LocalState()) {
        compose.activity.runOnUiThread {
            compose.activity.setContent {
                val night = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                val config = Configuration(LocalConfiguration.current).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                }
                CompositionLocalProvider(LocalConfiguration provides config) {
                    FamilyTodoTheme {
                        Surface { TodoRowView(todo, state, today, true, {}, {}, {}) }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private val today = LocalDate.of(2026, 12, 18)
}

package jp.yoh.android.familytodo.widget

import android.appwidget.AppWidgetManager
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.testing.unit.GlanceAppWidgetUnitTest
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasContentDescription
import androidx.glance.testing.unit.hasText
import androidx.glance.testing.unit.hasTextEqualTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.ZoneId
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.Category
import jp.yoh.android.familytodo.data.DeviceSettings
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Ordering
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.ViewTarget
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ウィジェットの中身（設計書5章）。端末内の状態から、見出しと行を正しく組み立てるかを確かめる。
 * バックエンドは使わない。広げたときの行数など、ランチャー上の見え方は手動チェックリスト。
 */
@RunWith(AndroidJUnit4::class)
class TodoWidgetContentTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val today = LocalDate.of(2026, 12, 18)
    private val now = Ordering.startOfDay(today, ZoneId.systemDefault()) + 10 * 3600_000L
    private fun s(id: Int) = context.getString(id)

    private fun todo(id: String, title: String, order: Double, category: String = "c1", f: (TodoItem) -> TodoItem = { it }) =
        f(TodoItem(id = id, categoryId = category, title = title, order = order))

    private val state = LocalState(
        uid = "me",
        familyId = "f1",
        memberUids = listOf("me"),
        memberNames = mapOf("me" to "ママ"),
        categories = mapOf("c1" to Category("c1", "買い物"), "c2" to Category("c2", "学校", 1.0)),
        todos = listOf(
            todo("a", "項目 その他", 1.0),
            todo("b", "項目 重要", 2.0) { it.copy(important = true) },
            todo("c", "項目 期限切れ", 3.0) { it.copy(dueDate = "2026-12-17") },
            todo("d", "項目 完了", 0.0) { it.copy(done = true, doneAt = now - 1000) },
            todo("e", "項目 学校", 4.0, category = "c2"),
        ).associateBy { it.id },
        settings = DeviceSettings(widgetTargets = mapOf(1 to ViewTarget.OfCategory("c1"), 7 to ViewTarget.OfCategory("c2"), 8 to ViewTarget.Important)),
    )

    /** 状態とウィジェットの見出しの状態を与えて中身を組み立て、assertions で確かめる */
    private fun check(
        state: LocalState,
        appWidgetId: Int = 1,
        status: WidgetStatus = WidgetStatus(),
        assertions: GlanceAppWidgetUnitTest.() -> Unit,
    ) = runGlanceAppWidgetUnitTest {
        setContext(context)
        provideComposable { GlanceTheme { WidgetContent(context, appWidgetId, state, status, today, now) } }
        assertions()
    }

    @Test
    fun rowsFollowTheListOrderUnderTheTargetName() = check(state) {
        // 期限切れ → 重要 → その他 → 今日の完了（一覧画面と同じ並び）
        val rows = onAllNodes(hasText("項目"))
        rows.assertCountEquals(4)
        rows[0].assert(hasTextEqualTo("項目 期限切れ"))
        rows[1].assert(hasTextEqualTo("項目 重要"))
        rows[2].assert(hasTextEqualTo("項目 その他"))
        rows[3].assert(hasTextEqualTo("項目 完了"))
        // カテゴリ名は見出しだけで、行には出さない（設計書5章）
        onAllNodes(hasText("買い物")).assertCountEquals(1)
    }

    /** 期限日は昨日・今日・明日と出し、設定をオフにすると曜日付きの日付で出す（設計書7章） */
    @Test
    fun dueDateFollowsTheRelativeDaysSetting() {
        check(state) {
            onNode(hasTextEqualTo("昨日")).assertExists()
            onAllNodes(hasTextEqualTo("12/17(木)")).assertCountEquals(0)
        }
        check(state.copy(settings = state.settings.copy(relativeDays = false))) {
            onNode(hasTextEqualTo("12/17(木)")).assertExists()
            onAllNodes(hasTextEqualTo("昨日")).assertCountEquals(0)
        }
    }

    /** メモの印は、メモのある行にだけ出す（設計書7章） */
    @Test
    fun noteMarkShowsOnlyWithANote() {
        fun withNotes(vararg notes: Pair<String, String>) =
            state.copy(todos = state.todos + notes.map { (id, note) -> id to state.todos.getValue(id).copy(note = note) })
        // a は未完了、d は完了済、b は空白だけ
        check(withNotes("a" to "低脂肪", "d" to "2本", "b" to " ")) {
            onAllNodes(hasContentDescription(s(R.string.has_note))).assertCountEquals(2)
        }
        check(state) { onAllNodes(hasContentDescription(s(R.string.has_note))).assertCountEquals(0) }
    }

    /** 上限を超えた分は出さず、末尾に残りの件数を出す（設計書5章） */
    @Test
    fun rowsBeyondTheLimitAreCounted() {
        fun withRows(n: Int) = state.copy(todos = (1..n).map { todo("t$it", "項目 $it", it.toDouble()) }.associateBy { it.id })
        check(withRows(Limits.WIDGET_ROWS)) {
            onAllNodes(hasText("項目")).assertCountEquals(Limits.WIDGET_ROWS)
            onAllNodes(hasText("ほか")).assertCountEquals(0)
        }
        check(withRows(Limits.WIDGET_ROWS + 3)) {
            onAllNodes(hasText("項目")).assertCountEquals(Limits.WIDGET_ROWS)
            onNode(hasTextEqualTo("項目 ${Limits.WIDGET_ROWS}")).assertExists()
            onNode(hasTextEqualTo(context.getString(R.string.widget_more, 3))).assertExists()
        }
    }

    @Test
    fun eachWidgetShowsItsOwnTarget() = check(state, appWidgetId = 7) {
        onNode(hasTextEqualTo("学校")).assertExists()
        onAllNodes(hasText("項目")).assertCountEquals(1)
        onNode(hasTextEqualTo("項目 学校")).assertExists()
    }

    @Test
    fun importantTargetShowsStarredTodos() = check(state, appWidgetId = 8) {
        onNode(hasTextEqualTo(s(R.string.target_important))).assertExists()
        onAllNodes(hasText("項目")).assertCountEquals(1)
        onNode(hasTextEqualTo("項目 重要")).assertExists()
    }

    @Test
    fun widgetWithoutATargetShowsMine() = check(state, appWidgetId = 99) {
        onNode(hasTextEqualTo(s(R.string.target_mine))).assertExists()
        onNode(hasTextEqualTo(s(R.string.widget_empty))).assertExists()
    }

    @Test
    fun headerShowsRefreshingAndOffline() {
        check(state, status = WidgetStatus(refreshing = true)) {
            onNode(hasTextEqualTo(s(R.string.widget_refreshing))).assertExists()
        }
        check(state, status = WidgetStatus(offline = true)) {
            onNode(hasTextEqualTo(s(R.string.widget_offline))).assertExists()
        }
        check(state) {
            onAllNodes(hasTextEqualTo(s(R.string.widget_refreshing))).assertCountEquals(0)
            onAllNodes(hasTextEqualTo(s(R.string.widget_offline))).assertCountEquals(0)
            onNode(hasContentDescription(s(R.string.widget_open_app))).assertExists()
            onNode(hasContentDescription(s(R.string.refresh))).assertExists()
            onNode(hasContentDescription(s(R.string.add))).assertExists()
        }
    }

    @Test
    fun emptyAndSignedOutStates() {
        check(state.copy(todos = emptyMap())) {
            onNode(hasTextEqualTo(s(R.string.widget_empty))).assertExists()
        }
        check(LocalState()) {
            onNode(hasTextEqualTo(s(R.string.widget_sign_in))).assertExists()
        }
    }

    /** 選択画面の見本は固定の3件で、期限日と割当者の印を付けない（設計書5章） */
    @Test
    fun previewShowsSampleTodos() {
        val preview = widgetPreviewState(context)
        assertTrue(preview.todos.values.all { it.dueDate == null && it.assigneeUid == null })
        check(preview, appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID) {
            onNode(hasTextEqualTo(s(R.string.widget_preview_category))).assertExists()
            onNode(hasTextEqualTo(s(R.string.widget_preview_todo_1))).assertExists()
            onNode(hasTextEqualTo(s(R.string.widget_preview_todo_2))).assertExists()
            onNode(hasTextEqualTo(s(R.string.widget_preview_todo_3))).assertExists()
            onAllNodes(hasContentDescription(s(R.string.mark_done))).assertCountEquals(3)
            onAllNodes(hasContentDescription(s(R.string.important_on))).assertCountEquals(1)
        }
    }
}

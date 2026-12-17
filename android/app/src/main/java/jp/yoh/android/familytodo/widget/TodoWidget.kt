package jp.yoh.android.familytodo.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import java.time.LocalDate
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.DueStatus
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Ordering
import jp.yoh.android.familytodo.data.TodoRow
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.sync.SyncResult
import jp.yoh.android.familytodo.ui.formatDue
import jp.yoh.android.familytodo.ui.initialOf
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** ウィジェットの見出しに出す状態（設計書5章「更新中」「オフライン」） */
data class WidgetStatus(val refreshing: Boolean = false, val offline: Boolean = false) {
    companion object {
        val flow = MutableStateFlow(WidgetStatus())
    }
}

object Widgets {
    /** すべてのウィジェットを、端末内のデータで描き直す */
    suspend fun updateAll(context: Context) {
        logFailure("update widgets") { TodoWidget().updateAll(context) }
    }

    /** ウィジェットからの操作は呼び出し元に失敗を返せないので、失敗はログに残す（中身は出さない） */
    suspend fun logFailure(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Widgets", "$what failed: ${e.javaClass.simpleName}")
        }
    }

    fun targetName(context: Context, state: LocalState, target: ViewTarget): String = when (target) {
        ViewTarget.All -> context.getString(R.string.target_all)
        ViewTarget.Mine -> context.getString(R.string.target_mine)
        is ViewTarget.OfCategory -> state.categories[target.categoryId]?.name ?: context.getString(R.string.target_all)
    }

    val KEY_TODO_ID = ActionParameters.Key<String>("todoId")
    val KEY_APPWIDGET_ID = ActionParameters.Key<Int>(AppWidgetManager.EXTRA_APPWIDGET_ID)
}

/**
 * ホーム画面ウィジェット（設計書5章）。データは DataStore から読み、Firestore には直接アクセスしない。
 * 行はカテゴリ名を出さない以外、TODO 一覧画面と同じ内容と並び順。
 */
class TodoWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val store = context.graph.store
        provideContent {
            val state by store.state.collectAsState(initial = null)
            val status by WidgetStatus.flow.collectAsState()
            GlanceTheme { Content(context, appWidgetId, state, status) }
        }
    }

    @Composable
    private fun Content(context: Context, appWidgetId: Int, state: LocalState?, status: WidgetStatus) {
        val root = GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground).cornerRadius(16.dp).padding(8.dp)
        if (state == null) {
            Box(root) {}
            return
        }
        if (state.uid == null || state.familyId == null) {
            Box(root.clickable(actionStartActivity<MainActivity>()), contentAlignment = Alignment.Center) {
                Text(context.getString(R.string.widget_sign_in), style = TextStyle(color = GlanceTheme.colors.onSurface))
            }
            return
        }
        val target = state.settings.widgetTargets[appWidgetId] ?: ViewTarget.All
        val today = LocalDate.now()
        val rows = Ordering.rows(state, target, state.settings.sortMode, today, System.currentTimeMillis(), Ordering.titleComparator())

        Column(root) {
            Header(context, appWidgetId, state, target, status)
            if (rows.isEmpty()) {
                Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(context.getString(R.string.widget_empty), style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant))
                }
            } else {
                LazyColumn(GlanceModifier.fillMaxSize()) {
                    items(rows, itemId = { it.todo.id.hashCode().toLong() }) { row ->
                        TodoLine(context, state, row, today, target)
                    }
                }
            }
        }
    }

    /** 見出し: 表示対象の名前（タップで選択ダイアログ）、更新ボタン、＋ボタン */
    @Composable
    private fun Header(context: Context, appWidgetId: Int, state: LocalState, target: ViewTarget, status: WidgetStatus) {
        Row(GlanceModifier.fillMaxWidth().padding(start = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                Widgets.targetName(context, state, target),
                maxLines = 1,
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontWeight = FontWeight.Bold, fontSize = 16.sp),
                modifier = GlanceModifier.defaultWeight().clickable(
                    actionStartActivity<WidgetTargetActivity>(actionParametersOf(Widgets.KEY_APPWIDGET_ID to appWidgetId)),
                ),
            )
            val note = when {
                status.refreshing -> context.getString(R.string.widget_refreshing)
                status.offline -> context.getString(R.string.widget_offline)
                else -> null
            }
            if (note != null) {
                Text(note, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp))
                Spacer(GlanceModifier.width(4.dp))
            }
            val refresh = GlanceModifier.size(36.dp).padding(6.dp)
            Image(
                ImageProvider(R.drawable.ic_refresh),
                contentDescription = context.getString(R.string.refresh),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
                // 取得中は押せなくする
                modifier = if (status.refreshing) refresh else refresh.clickable(actionRunCallback<RefreshAction>()),
            )
            Image(
                ImageProvider(R.drawable.ic_add),
                contentDescription = context.getString(R.string.add),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
                modifier = GlanceModifier.size(36.dp).padding(6.dp).clickable(
                    actionStartActivity<WidgetSheetActivity>(WidgetSheetActivity.addParams(target, state.uid)),
                ),
            )
        }
    }

    /** 1行: チェックボックス、タイトル、期限日、割当者の頭文字、星。行（チェックと星以外）のタップで編集シート */
    @Composable
    private fun TodoLine(context: Context, state: LocalState, row: TodoRow, today: LocalDate, target: ViewTarget) {
        val t = row.todo
        val idParam = actionParametersOf(Widgets.KEY_TODO_ID to t.id)
        Row(
            GlanceModifier.fillMaxWidth().padding(vertical = 2.dp)
                .clickable(actionStartActivity<WidgetSheetActivity>(WidgetSheetActivity.editParams(t.id))),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                ImageProvider(if (t.done) R.drawable.ic_checkbox_on else R.drawable.ic_checkbox_off),
                contentDescription = context.getString(if (t.done) R.string.mark_undone else R.string.mark_done),
                colorFilter = ColorFilter.tint(if (t.done) GlanceTheme.colors.primary else GlanceTheme.colors.onSurfaceVariant),
                modifier = GlanceModifier.size(40.dp).padding(8.dp).clickable(actionRunCallback<ToggleDoneAction>(idParam)),
            )
            Text(
                t.title,
                maxLines = 2,
                style = TextStyle(
                    color = if (t.done) GlanceTheme.colors.onSurfaceVariant else GlanceTheme.colors.onSurface,
                    textDecoration = if (t.done) TextDecoration.LineThrough else TextDecoration.None,
                    fontSize = 14.sp,
                ),
                modifier = GlanceModifier.defaultWeight(),
            )
            t.dueDate?.let { due ->
                val color = when {
                    t.done -> GlanceTheme.colors.onSurfaceVariant
                    else -> when (Ordering.dueStatus(due, today)) {
                        DueStatus.OVERDUE -> GlanceTheme.colors.error
                        DueStatus.TODAY -> ColorProvider(day = Color(0xFFE65100), night = Color(0xFFFFB74D))
                        else -> GlanceTheme.colors.onSurfaceVariant
                    }
                }
                Text(formatDue(due, today), style = TextStyle(color = color, fontSize = 12.sp), modifier = GlanceModifier.padding(horizontal = 4.dp))
            }
            initialOf(state, t.assigneeUid)?.let { initial ->
                Box(
                    GlanceModifier.size(22.dp).cornerRadius(11.dp).background(GlanceTheme.colors.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(initial, style = TextStyle(color = GlanceTheme.colors.onSecondaryContainer, fontSize = 11.sp))
                }
            }
            Image(
                ImageProvider(if (t.important) R.drawable.ic_star else R.drawable.ic_star_border),
                contentDescription = context.getString(if (t.important) R.string.important_on else R.string.important_off),
                colorFilter = ColorFilter.tint(
                    if (t.important) ColorProvider(day = Color(0xFFF9A825), night = Color(0xFFFFD54F)) else GlanceTheme.colors.onSurfaceVariant,
                ),
                modifier = GlanceModifier.size(40.dp).padding(8.dp).clickable(actionRunCallback<ToggleImportantAction>(idParam)),
            )
        }
    }
}

class ToggleDoneAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[Widgets.KEY_TODO_ID] ?: return
        Widgets.logFailure("toggle done") { context.graph.repo.toggleDone(id) }
    }
}

class ToggleImportantAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[Widgets.KEY_TODO_ID] ?: return
        Widgets.logFailure("toggle important") { context.graph.repo.toggleImportant(id) }
    }
}

/** 更新ボタン。TODO 一覧画面と同じ取得処理をすぐに1回行う（設計書5章） */
class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        if (WidgetStatus.flow.value.refreshing) return
        WidgetStatus.flow.update { it.copy(refreshing = true, offline = false) }
        Widgets.updateAll(context)
        val result = context.graph.sync.sync()
        WidgetStatus.flow.update { WidgetStatus(refreshing = false, offline = result is SyncResult.Offline) }
        Widgets.updateAll(context)
        if (result is SyncResult.Offline) {
            delay(3000)
            WidgetStatus.flow.update { it.copy(offline = false) }
            Widgets.updateAll(context)
        }
    }
}

class TodoWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodoWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val pending = goAsync()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            try {
                context.graph.repo.removeWidgets(appWidgetIds)
            } finally {
                pending.finish()
            }
        }
    }
}

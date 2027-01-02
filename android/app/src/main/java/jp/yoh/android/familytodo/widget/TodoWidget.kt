package jp.yoh.android.familytodo.widget

import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.Context
import android.util.Log
import android.util.TypedValue
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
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
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import java.time.LocalDate
import java.util.UUID
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.DueStatus
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Ordering
import jp.yoh.android.familytodo.data.TodoRow
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.data.undoable
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.sync.Work
import jp.yoh.android.familytodo.ui.AppColors
import jp.yoh.android.familytodo.ui.AssigneeMark
import jp.yoh.android.familytodo.ui.NOTE_MARK_SP
import jp.yoh.android.familytodo.ui.UNDO_ALPHA
import jp.yoh.android.familytodo.ui.UNDO_SIZE
import jp.yoh.android.familytodo.ui.assigneeMarkOf
import jp.yoh.android.familytodo.ui.doneAlpha
import jp.yoh.android.familytodo.ui.formatDue
import jp.yoh.android.familytodo.ui.targetName
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * ウィジェットの見出しに出す状態（設計書5章「更新中」「オフライン」）。
 * [refreshId] は、いまの表示を出している更新の作業。押し直しで置き換えられた前の作業が、あとから表示を消さないように見分ける
 */
data class WidgetStatus(val refreshing: Boolean = false, val offline: Boolean = false, val refreshId: UUID? = null) {
    /** 更新を始めた */
    fun started(id: UUID) = WidgetStatus(refreshing = true, refreshId = id)

    /** 更新が終わった。[offline] なら「オフライン」を出す。次の更新が始まっていれば何も変えない */
    fun finished(id: UUID, offline: Boolean) = if (id == refreshId) copy(refreshing = false, offline = offline) else this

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
        // 先に読んでおき、設定した透過度と違う背景が一瞬出ないようにする
        val initial = store.current()
        provideContent {
            val state by store.state.collectAsState(initial)
            val status by WidgetStatus.flow.collectAsState()
            GlanceTheme { WidgetContent(context, appWidgetId, state, status, LocalDate.now(), System.currentTimeMillis()) }
        }
    }

    /** ウィジェットの選択画面に出す見本。登録は WidgetPreview.register で行う */
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val state = widgetPreviewState(context)
        provideContent {
            GlanceTheme {
                WidgetContent(
                    context, AppWidgetManager.INVALID_APPWIDGET_ID, state, WidgetStatus(), LocalDate.now(), System.currentTimeMillis(),
                )
            }
        }
    }

    /**
     * ホーム画面から外されたら、表示対象の設定も消す。
     * レシーバーの onDeleted では行わない（Glance が先に goAsync を使うので、もう一度呼ぶと null が返る）
     */
    override suspend fun onDelete(context: Context, glanceId: GlanceId) {
        context.graph.repo.removeWidgets(intArrayOf(GlanceAppWidgetManager(context).getAppWidgetId(glanceId)))
    }
}

/**
 * 背景と同じ色を、不透明度 [alpha] で敷く。
 * 色は計算せずに渡し、ダークモードや壁紙の切り替えに端末側で追従させる（設計書15章）
 */
@Composable
private fun GlanceModifier.widgetBackground(alpha: Float): GlanceModifier = background(
    ImageProvider(R.drawable.widget_background),
    alpha = alpha,
    contentScale = ContentScale.FillBounds,
    colorFilter = ColorFilter.tint(GlanceTheme.colors.widgetBackground),
)

/** 文字の後ろの下地。背景を大きく透かしたときだけ敷く（設計書5章） */
@Composable
private fun GlanceModifier.plate(state: LocalState): GlanceModifier {
    val alpha = state.settings.widgetPlateAlpha
    return if (alpha > 0f) widgetBackground(alpha).cornerRadius(12.dp) else this
}

/**
 * ウィジェットの中身。状態と時刻を受け取って描くだけにし、テスト（TodoWidgetContentTest）から直接呼べるようにする。
 */
@Composable
internal fun WidgetContent(
    context: Context,
    appWidgetId: Int,
    state: LocalState,
    status: WidgetStatus,
    today: LocalDate,
    now: Long,
) {
    // 透かすのは背景だけ。文字の後ろは plate で補う
    val root = GlanceModifier.fillMaxSize().widgetBackground(state.settings.widgetBackgroundAlpha)
        .cornerRadius(16.dp).padding(8.dp)
    if (state.uid == null || state.familyId == null) {
        Box(root.clickable(actionStartActivity<MainActivity>()), contentAlignment = Alignment.Center) {
            Text(
                context.getString(R.string.widget_sign_in),
                style = TextStyle(color = GlanceTheme.colors.onSurface),
                modifier = GlanceModifier.plate(state).padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        return
    }
    val target = state.settings.widgetTarget(appWidgetId)
    val rows = Ordering.rows(state, target, today, now, Ordering.titleComparator())

    Column(root) {
        Header(context, appWidgetId, state, target, status)
        if (rows.isEmpty()) {
            Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    context.getString(R.string.widget_empty),
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant),
                    modifier = GlanceModifier.plate(state).padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        } else {
            LazyColumn(GlanceModifier.fillMaxSize()) {
                items(rows.take(Limits.WIDGET_ROWS), itemId = { it.todo.id.hashCode().toLong() }) { row ->
                    TodoLine(context, state, row, today, now)
                }
                val rest = rows.size - Limits.WIDGET_ROWS
                // 行の itemId は Int の範囲なので、重ならない
                if (rest > 0) item(itemId = Long.MAX_VALUE) { MoreLine(context, appWidgetId, state, rest) }
            }
        }
    }
}

/** 見出し: 表示対象の名前（タップで選択ダイアログ）、アプリを開くボタン、更新ボタン、＋ボタン */
@Composable
private fun Header(context: Context, appWidgetId: Int, state: LocalState, target: ViewTarget, status: WidgetStatus) {
    Box(GlanceModifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Row(GlanceModifier.fillMaxWidth().plate(state).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                targetName(context, state, target),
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
            Image(
                ImageProvider(R.drawable.ic_open_in_new),
                contentDescription = context.getString(R.string.widget_open_app),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
                modifier = GlanceModifier.size(36.dp).padding(6.dp).clickable(
                    actionStartActivity<MainActivity>(actionParametersOf(Widgets.KEY_APPWIDGET_ID to appWidgetId)),
                ),
            )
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
                    actionStartActivity<WidgetSheetActivity>(WidgetSheetActivity.addParams(appWidgetId)),
                ),
            )
        }
    }
}

/** 割当者の頭文字の大きさ（sp） */
private const val BADGE_TEXT_SP = 14f

/**
 * 割当者の印の大きさ。大きな文字の設定でも頭文字が欠けないよう、頭文字の大きさに合わせて広げる。
 * 端末は大きい文字ほど拡大を控えるので、印の大きさを sp で決めると、頭文字の広がりに追いつかない
 */
private fun badgeSize(context: Context): Dp = (textSize(context, BADGE_TEXT_SP) * 1.5f).coerceAtLeast(26.dp)

/** [sp] の大きさの文字が、端末の文字の大きさの設定で実際に何 dp になるか */
private fun textSize(context: Context, sp: Float): Dp {
    val metrics = context.resources.displayMetrics
    return (TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, metrics) / metrics.density).dp
}

/**
 * 行のチェックボックスと星。完了済は薄くし、取り消せる間 [undoable] は後ろに薄い丸を出す（設計書7章）。
 * 丸はアプリと違って欠けさせない。細かく描き直すと電池を使い、ホーム画面への反映も遅れるため
 */
@Composable
private fun RowIcon(@DrawableRes icon: Int, description: String, color: ColorProvider, done: Boolean, undoable: Boolean, onClick: Action) {
    Box(GlanceModifier.size(40.dp), contentAlignment = Alignment.Center) {
        if (undoable) {
            Image(
                ImageProvider(R.drawable.circle),
                contentDescription = null,
                alpha = UNDO_ALPHA,
                colorFilter = ColorFilter.tint(color),
                modifier = GlanceModifier.size(UNDO_SIZE),
            )
        }
        Image(
            ImageProvider(icon),
            contentDescription = description,
            alpha = doneAlpha(done),
            colorFilter = ColorFilter.tint(color),
            modifier = GlanceModifier.size(40.dp).padding(8.dp).clickable(onClick),
        )
    }
}

/** 割当者の印（設計書7章）。完了済は丸だけを薄くし、頭文字は読めるようにそのまま出す */
@Composable
private fun AssigneeBadge(context: Context, mark: AssigneeMark, done: Boolean) {
    val size = badgeSize(context)
    val colors = GlanceTheme.colors
    val background = mark.color?.let { ColorProvider(day = it.light, night = it.dark) } ?: colors.secondaryContainer
    val foreground =
        if (mark.color == null) colors.onSecondaryContainer
        else ColorProvider(day = AppColors.OnMemberLight, night = AppColors.OnMemberDark)
    Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
        Image(
            ImageProvider(R.drawable.circle),
            contentDescription = null,
            alpha = doneAlpha(done),
            colorFilter = ColorFilter.tint(background),
            modifier = GlanceModifier.size(size),
        )
        Text(mark.initial, style = TextStyle(color = foreground, fontSize = BADGE_TEXT_SP.sp, fontWeight = FontWeight.Bold))
    }
}

/** 完了済の行の文字色。リソースの色を渡す関数は Glance の中だけの扱いなので、lint の警告を止める */
@SuppressLint("RestrictedApi")
private val doneTextColor = ColorProvider(R.color.widget_done_text)

/** 1行: チェックボックス、タイトル（下にメモの印）、期限日、割当者の印、星。行（チェックと星以外）のタップで編集シート */
@Composable
private fun TodoLine(context: Context, state: LocalState, row: TodoRow, today: LocalDate, now: Long) {
    val t = row.todo
    val undo = state.undoable(t, now)
    val idParam = actionParametersOf(Widgets.KEY_TODO_ID to t.id)
    val colors = GlanceTheme.colors
    // 余白は外側に付け、下地と下地の間から壁紙を見せる
    Box(GlanceModifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(
            GlanceModifier.fillMaxWidth().plate(state)
                .clickable(actionStartActivity<WidgetSheetActivity>(WidgetSheetActivity.editParams(t.id))),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowIcon(
                if (t.done) R.drawable.ic_checkbox_on else R.drawable.ic_checkbox_off,
                context.getString(if (t.done) R.string.mark_undone else R.string.mark_done),
                if (t.done) colors.primary else colors.onSurfaceVariant,
                t.done,
                undo.done != null,
                actionRunCallback<ToggleDoneAction>(idParam),
            )
            Column(GlanceModifier.defaultWeight()) {
                Text(
                    t.title,
                    maxLines = 2,
                    style = TextStyle(
                        color = if (t.done) doneTextColor else colors.onSurface,
                        textDecoration = if (t.done) TextDecoration.LineThrough else TextDecoration.None,
                        fontSize = 14.sp,
                    ),
                )
                if (t.hasNote) {
                    Image(
                        ImageProvider(R.drawable.ic_note),
                        contentDescription = context.getString(R.string.has_note),
                        alpha = doneAlpha(t.done),
                        colorFilter = ColorFilter.tint(colors.onSurfaceVariant),
                        modifier = GlanceModifier.size(textSize(context, NOTE_MARK_SP)),
                    )
                }
            }
            t.dueDate?.let { due ->
                val status = Ordering.dueStatus(due, today)
                val color = when {
                    t.done -> doneTextColor
                    status == DueStatus.OVERDUE -> colors.error
                    status == DueStatus.TODAY -> ColorProvider(day = AppColors.DueTodayLight, night = AppColors.DueTodayDark)
                    else -> colors.onSurfaceVariant
                }
                Text(
                    formatDue(due, today, state.settings.relativeDays),
                    style = TextStyle(color = color, fontSize = 12.sp),
                    modifier = GlanceModifier.padding(horizontal = 4.dp),
                )
            }
            assigneeMarkOf(state, t.assigneeUid)?.let { AssigneeBadge(context, it, t.done) }
            RowIcon(
                if (t.important) R.drawable.ic_star else R.drawable.ic_star_border,
                context.getString(if (t.important) R.string.important_on else R.string.important_off),
                if (t.important) ColorProvider(day = AppColors.StarLight, night = AppColors.StarDark) else colors.onSurfaceVariant,
                t.done,
                undo.important != null,
                actionRunCallback<ToggleImportantAction>(idParam),
            )
        }
    }
}

/** 出しきれない件数。タップすると、ウィジェットと同じ対象のタブをアプリで開く（設計書5章） */
@Composable
private fun MoreLine(context: Context, appWidgetId: Int, state: LocalState, rest: Int) {
    Box(GlanceModifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Box(
            GlanceModifier.fillMaxWidth().height(40.dp).plate(state).clickable(
                actionStartActivity<MainActivity>(actionParametersOf(Widgets.KEY_APPWIDGET_ID to appWidgetId)),
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                context.getString(R.string.widget_more, rest),
                maxLines = 1,
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp),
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
        val id = UUID.randomUUID()
        WidgetStatus.flow.update { it.started(id) }
        // 取得そのものは WidgetRefreshWorker で行う（ここで待つと ANR になりうる）。
        // 描き直しが途中で止まっても「更新中」のまま残らないよう、先に登録する
        Work.refreshWidget(context, id)
        Widgets.updateAll(context)
    }
}

class TodoWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodoWidget()
}

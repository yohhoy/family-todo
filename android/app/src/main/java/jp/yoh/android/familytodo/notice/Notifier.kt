package jp.yoh.android.familytodo.notice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.time.LocalDate
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.ui.formatDue
import jp.yoh.android.familytodo.widget.WidgetSheetActivity

/** お知らせを端末の通知に出す（設計書9章）。出すかどうかと中身は Notices.kt で決める */
object Notifier {
    const val CHANNEL_DUE = "due"
    const val CHANNEL_ASSIGNED = "assigned"
    private const val ID_DUE = 1
    private const val ID_ASSIGNED = 2

    /** 種類ごとに音や振動を変えられるよう、チャンネルを分ける。アプリの起動のたびに呼んでよい */
    fun createChannels(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_DUE, context.getString(R.string.notice_due), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CHANNEL_ASSIGNED, context.getString(R.string.notice_assigned), NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
    }

    fun isPermitted(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** 期限のお知らせ。前の日のものが残っていれば置き換わる */
    fun showDue(context: Context, digest: DueDigest) {
        val overdue = if (digest.overdue > 0) context.getString(R.string.notice_overdue_count, digest.overdue) else null
        val title = context.getString(R.string.notice_due_title, digest.todos.size)
        post(context, null, ID_DUE, build(context, CHANNEL_DUE, title, digest.todos, listOfNotNull(overdue)) { it.title })
    }

    /** 担当のお知らせ。一度に見つかったものは1通にまとめる */
    fun showAssigned(context: Context, todos: List<TodoItem>, today: LocalDate, relativeDays: Boolean) {
        if (todos.isEmpty()) return
        val title =
            if (todos.size == 1) context.getString(R.string.notice_assigned_title) else context.getString(R.string.notice_assigned_title_many, todos.size)
        val notification = build(context, CHANNEL_ASSIGNED, title, todos, emptyList()) { t ->
            t.dueDate?.let { context.getString(R.string.notice_with_due, t.title, formatDue(it, today, relativeDays)) } ?: t.title
        }
        // 前のお知らせを消さないよう、TODO ごとに別の通知にする
        post(context, todos.first().id, ID_ASSIGNED, notification)
    }

    private fun build(
        context: Context,
        channel: String,
        title: String,
        todos: List<TodoItem>,
        footer: List<String>,
        line: (TodoItem) -> String,
    ): Notification {
        val shown = todos.take(NOTICE_LINES).map(line)
        val rest = todos.size - shown.size
        val lines = shown + listOfNotNull(if (rest > 0) context.getString(R.string.notice_rest, rest) else null) + footer
        val style = Notification.InboxStyle()
        lines.forEach(style::addLine)
        return Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_check)
            .setContentTitle(title)
            // 畳んだときは1行なので、つないで出す
            .setContentText(lines.joinToString("、"))
            .setStyle(style)
            .setContentIntent(contentIntent(context, todos))
            .setAutoCancel(true)
            // ロック画面で内容を隠す設定の端末では、タイトルを出さない
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .build()
    }

    /** 1件だけなら編集シート、複数なら一覧の「自分の担当」を開く */
    private fun contentIntent(context: Context, todos: List<TodoItem>): PendingIntent {
        val intent = todos.singleOrNull()?.let { WidgetSheetActivity.noticeIntent(context, it.id) } ?: MainActivity.mineIntent(context)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun post(context: Context, tag: String?, id: Int, notification: Notification) {
        if (!isPermitted(context)) return
        context.getSystemService(NotificationManager::class.java).notify(tag, id, notification)
    }
}

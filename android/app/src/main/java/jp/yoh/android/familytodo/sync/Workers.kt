package jp.yoh.android.familytodo.sync

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.firebase.firestore.Source
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.ApiException
import jp.yoh.android.familytodo.data.Field
import jp.yoh.android.familytodo.data.Refs
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.isOffline
import jp.yoh.android.familytodo.data.isPermissionDenied
import jp.yoh.android.familytodo.data.toTodo
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.widget.Widgets
import jp.yoh.android.familytodo.widget.WidgetStatus
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** サーバーからの取得（FCM を受けたときと定期更新） */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = applicationContext.graph
        // 自分が送った通知なら何もしない（トピック送信では送信元を除けないため、設計書12章）
        val sender = inputData.getString(KEY_SENDER)
        if (sender != null && sender == graph.installationId()) return Result.success()

        val result = graph.sync.sync()
        Widgets.updateAll(applicationContext)
        return when (result) {
            is SyncResult.Offline, is SyncResult.Failed -> if (runAttemptCount < 3) Result.retry() else Result.success()
            else -> Result.success()
        }
    }

    companion object {
        const val KEY_SENDER = "sender"
    }
}

/**
 * 家族への通知（設計書11章「即応性と通信量の改善」の1）。
 * 書き込みがサーバーに届いたことを確かめてから、未送信だった TODO をサーバーから読み直して端末内と突き合わせ、
 * そのあと Workers の /notify を呼ぶ。
 */
class NotifyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = applicationContext.graph
        val store = graph.store
        val familyId = store.current().familyId ?: return Result.success()
        if (graph.auth().currentUser == null) return Result.success()
        val db = graph.db()

        try {
            withTimeout(60_000) { db.waitForPendingWrites().await() }
        } catch (e: TimeoutCancellationException) {
            return Result.retry()
        }

        // 未送信だった操作が拒否されていないか、サーバーの内容と突き合わせる
        val snapshot = store.current().pending
        var lost = false
        for ((id, fields) in snapshot) {
            val server: TodoItem? = try {
                Refs.todos(db, familyId).document(id).get(Source.SERVER).await().toTodo()
            } catch (e: Exception) {
                if (e.isPermissionDenied) return Result.success() // 家族から外された
                return if (e.isOffline) Result.retry() else Result.failure()
            }
            val local = store.current().todos[id]
            store.update { s ->
                if (server == null || server.deleted) {
                    // 削除された TODO への操作は失われた（自分で削除したなら問題ない）
                    if (local != null && Field.DELETED !in fields) lost = true
                    s.copy(todos = s.todos - id)
                } else {
                    if (Field.DELETED in fields) {
                        lost = true // 削除が拒否された
                    } else if (local != null && fields.any { !sameField(it, local, server) }) {
                        // 2人が同じ TODO を完了した場合は、失われた変更がないので何も表示しない
                        val bothDone = Field.DONE in fields && local.done && server.done
                        if (!(bothDone && fields.all { it == Field.DONE || sameField(it, local, server) })) lost = true
                    }
                    s.copy(todos = s.todos + (id to server))
                }
            }
        }
        store.update { s -> s.copy(pending = s.pending.filter { (id, f) -> snapshot[id] != f }) }
        Widgets.updateAll(applicationContext)
        if (lost) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(applicationContext, R.string.save_failed, Toast.LENGTH_SHORT).show()
            }
        }

        return try {
            graph.api.notify(graph.installationId())
            Result.success()
        } catch (e: ApiException) {
            when {
                e.status == 403 || e.status == 400 -> Result.success()
                runAttemptCount < 5 -> Result.retry()
                else -> Result.failure()
            }
        }
    }

    private fun sameField(field: String, a: TodoItem, b: TodoItem): Boolean = when (field) {
        Field.TITLE -> a.title == b.title
        Field.NOTE -> a.note == b.note
        Field.CATEGORY_ID -> a.categoryId == b.categoryId
        Field.DONE -> a.done == b.done && a.doneBy == b.doneBy
        Field.ASSIGNEE -> a.assigneeUid == b.assigneeUid
        Field.DUE_DATE -> a.dueDate == b.dueDate
        Field.IMPORTANT -> a.important == b.important
        Field.ORDER -> a.order == b.order
        else -> true
    }
}

/** 猶予期間が過ぎた TODO を並べ直すため、ウィジェットを描き直す */
class GraceExpiryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val now = System.currentTimeMillis()
        applicationContext.graph.store.update { s -> s.copy(grace = s.grace.filterValues { it.until > now }) }
        Widgets.updateAll(applicationContext)
        Log.d("GraceExpiry", "widgets re-sorted")
        return Result.success()
    }
}

/**
 * ウィジェットの更新ボタン（設計書5章）。取得中は見出しに「更新中」、オフラインなら「オフライン」を短く出す。
 * 途中で失敗・中断しても「更新中」のまま押せなくならないよう、最後に必ず表示を戻す
 */
class WidgetRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        var result: SyncResult? = null
        try {
            WidgetStatus.flow.update { it.copy(refreshing = true, offline = false) }
            Widgets.updateAll(applicationContext)
            result = applicationContext.graph.sync.sync()
        } finally {
            WidgetStatus.flow.update { WidgetStatus(refreshing = false, offline = result is SyncResult.Offline) }
            withContext(NonCancellable) { Widgets.updateAll(applicationContext) }
        }
        if (result is SyncResult.Offline) {
            delay(OFFLINE_LABEL_MS)
            WidgetStatus.flow.update { it.copy(offline = false) }
            Widgets.updateAll(applicationContext)
        }
        return Result.success()
    }

    private companion object {
        const val OFFLINE_LABEL_MS = 3000L
    }
}

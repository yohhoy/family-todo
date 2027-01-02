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
import jp.yoh.android.familytodo.data.Refs
import jp.yoh.android.familytodo.data.isOffline
import jp.yoh.android.familytodo.data.isPermissionDenied
import jp.yoh.android.familytodo.data.toCategory
import jp.yoh.android.familytodo.data.toTodo
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.widget.Widgets
import jp.yoh.android.familytodo.widget.WidgetStatus
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** この端末が送った通知か。送信元か自分の ID が分からないときは、取りこぼさないよう他の端末からとして扱う */
internal fun isOwnNotification(sender: String?, installationId: String?): Boolean = sender != null && sender == installationId

/** サーバーからの取得（FCM を受けたときと定期更新） */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = applicationContext.graph
        // 自分が送った通知なら何もしない（トピック送信では送信元を除けないため、設計書12章）
        val sender = inputData.getString(KEY_SENDER)
        if (isOwnNotification(sender, graph.installationId())) return Result.success()

        val result = graph.sync.sync()
        Widgets.updateAll(applicationContext)
        return afterSync(result, runAttemptCount)
    }

    companion object {
        const val KEY_SENDER = "sender"
    }
}

/**
 * 家族への通知（設計書11章「即応性と通信量の改善」の1）。
 * 書き込みがサーバーに届いたことを確かめてから、未送信だった TODO とカテゴリをサーバーから読み直して端末内と突き合わせ、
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
        val lost = try {
            reconcilePending(
                current = store::current,
                update = { store.update(it) },
                readTodo = { Refs.todos(db, familyId).document(it).get(Source.SERVER).await().toTodo() },
                readCategory = { Refs.categories(db, familyId).document(it).get(Source.SERVER).await().toCategory() },
                onAssigned = graph::showAssigned,
            )
        } catch (e: CancellationException) {
            throw e // 次の操作で登録し直された
        } catch (e: Exception) {
            return afterReconcileError(permissionDenied = e.isPermissionDenied, offline = e.isOffline, runAttemptCount)
        }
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
            afterNotifyError(e.status, runAttemptCount)
        }
    }
}

/** 端末内のデータだけでウィジェットを描き直す（1時間おき。オフラインでも日付の変わり目を反映する） */
class WidgetRedrawWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Widgets.updateAll(applicationContext)
        return Result.success()
    }
}

/** 猶予期間が過ぎた TODO を並べ直すため、ウィジェットを描き直す */
class GraceExpiryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val now = System.currentTimeMillis()
        applicationContext.graph.store.update { s -> s.copy(grace = s.grace.filterValues { it.until > now }) }
        Widgets.updateAll(applicationContext)
        return Result.success()
    }
}

/**
 * ウィジェットの更新ボタン（設計書5章）。取得中は見出しに「更新中」、オフラインなら「オフライン」を短く出す。
 * 途中で失敗・中断しても「更新中」のまま押せなくならないよう、最後に必ず表示を戻す。
 * 次に押した分の作業に置き換えられたときは、その作業の表示を消さない（WidgetStatus が見分ける）
 */
class WidgetRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        var result: SyncResult? = null
        try {
            WidgetStatus.flow.update { it.started(id) }
            Widgets.updateAll(applicationContext)
            result = syncWithRetry(onTimeout = { Log.w(TAG, "widget refresh timed out") }) {
                applicationContext.graph.sync.sync()
            }
        } finally {
            WidgetStatus.flow.update { it.finished(id, offline = result is SyncResult.Offline) }
            withContext(NonCancellable) { Widgets.updateAll(applicationContext) }
        }
        if (result is SyncResult.Offline) {
            delay(OFFLINE_LABEL_MS)
            WidgetStatus.flow.update { it.finished(id, offline = false) }
            Widgets.updateAll(applicationContext)
        }
        return Result.success()
    }

    private companion object {
        const val TAG = "WidgetRefresh"
        const val OFFLINE_LABEL_MS = 3000L
    }
}

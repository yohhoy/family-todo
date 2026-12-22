package jp.yoh.android.familytodo.notice

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.time.ZoneId
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Ordering
import jp.yoh.android.familytodo.graph
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

/** 期限のお知らせを、設定の時刻に1日1回出す（設計書9章・15章） */
object DueReminder {
    /**
     * 時刻を過ぎていればお知らせを出し、次の1回のアラームを登録する。何度呼んでも、同じ日に2回は出ない。
     * アラームのほか、アプリのプロセスの起動、端末の再起動、時刻とタイムゾーンの変更、設定の変更のたびに呼ぶ
     */
    suspend fun run(context: Context, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()) {
        var digest: DueDigest? = null
        val state = context.graph.store.update { s ->
            digest = null
            when {
                s.dueCheckedOn == null -> s.dueNoticeStarted(now, zone)
                s.isDueNoticeTime(now, zone) -> {
                    digest = s.dueDigest(now, zone, Ordering.titleComparator())
                    s.dueChecked(now, zone)
                }
                else -> s
            }
        }
        digest?.let { Notifier.showDue(context, it) }
        schedule(context, state, now, zone)
    }

    private fun schedule(context: Context, state: LocalState, now: Long, zone: ZoneId) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, DueReminderReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // 正確なアラームは専用の権限が要るので使わない。最大で1時間ほど遅れる
        if (state.settings.dueNotice) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, state.nextDueNoticeAt(now, zone), intent)
        } else {
            alarms.cancel(intent)
        }
    }
}

/** 期限のお知らせのアラームと、アラームを登録し直すきっかけ（端末の再起動、時刻とタイムゾーンの変更）を受ける */
class DueReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        app.graph.appScope.launch {
            try {
                DueReminder.run(app)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("DueReminder", "due notice failed: ${e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }
}

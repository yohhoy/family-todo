package jp.yoh.android.familytodo.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

/** 家族への通知の登録（設計書11章「即応性と通信量の改善」の1）。動き出さないよう、猶予期間を長くして登録内容だけを見る */
@RunWith(AndroidJUnit4::class)
class NotifyWorkTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val workManager = WorkManager.getInstance(context)

    @After
    fun cancel() {
        workManager.cancelUniqueWork(Work.NOTIFY).result.get()
    }

    /** 登録は順に処理されるので、登録のすぐあとに読んでも、その登録が反映されている */
    private fun waiting(): WorkInfo =
        workManager.getWorkInfosForUniqueWork(Work.NOTIFY).get().single { !it.state.isFinished }

    /** 猶予期間だけ遅らせ、次の操作があれば登録し直すので、通知は最後の操作から1回だけ */
    @Test
    fun eachOperationReplacesTheWaitingNotification() {
        Work.scheduleNotify(context, graceSeconds = 600)
        val first = waiting()
        assertEquals(TimeUnit.SECONDS.toMillis(600), first.initialDelayMillis)
        assertEquals(NetworkType.CONNECTED, first.constraints.requiredNetworkType)

        Work.scheduleNotify(context, graceSeconds = 900)
        val second = waiting()
        assertNotEquals(first.id, second.id)
        assertEquals(TimeUnit.SECONDS.toMillis(900), second.initialDelayMillis)
    }
}

package jp.yoh.android.familytodo.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** アプリの起動時に登録する定期的な作業（設計書8章・11章） */
@RunWith(AndroidJUnit4::class)
class PeriodicWorkTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun registered(name: String): WorkInfo = runBlocking {
        withTimeout(10_000) {
            WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(name).first { it.isNotEmpty() }.single()
        }
    }

    /** 日付の変わり目はオフラインでも1時間以内に反映するので、描き直しに通信の条件を付けない */
    @Test
    fun widgetsAreRedrawnHourlyEvenOffline() {
        val work = registered(Work.PERIODIC_REDRAW)
        assertEquals(NetworkType.NOT_REQUIRED, work.constraints.requiredNetworkType)
        assertEquals(TimeUnit.HOURS.toMillis(1), work.periodicityInfo?.repeatIntervalMillis)
    }

    @Test
    fun syncRunsHourlyWhenOnline() {
        val work = registered(Work.PERIODIC)
        assertEquals(NetworkType.CONNECTED, work.constraints.requiredNetworkType)
        assertEquals(TimeUnit.HOURS.toMillis(1), work.periodicityInfo?.repeatIntervalMillis)
    }
}

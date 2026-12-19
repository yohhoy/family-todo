package jp.yoh.android.familytodo.e2e

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import androidx.work.WorkManager
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.sync.Work
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 更新通知の E2E（設計書11章・12章）。FCM の配信そのものは手動チェックリスト。
 * 実行方法は FamilyTodoE2ETest と同じ
 */
@RunWith(AndroidJUnit4::class)
class NotificationE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)

    @Before
    fun setUp() {
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    /** 自分の端末が送った通知では取得せず、家族の端末からの通知では取得して一覧に出す */
    @Test
    fun onlyNotificationsFromOtherDevicesFetch() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = Backend.list("families/$familyId/categories").keys.single()
            val papa = addFamilyMember("パパ")
            context.graph.cachedInstallationId = "my-device"
            // 家族を作ったときの取得（トピック登録の待ちを含む）が終わってから始める
            tapRefresh()
            compose.waitUntil(30_000) { runBlocking { papa.uid in context.graph.store.current().memberUids } }

            Backend.addTodoAs(papa, familyId, categoryId, "milk", "Buy milk")
            receiveNotification(sender = "my-device")
            compose.waitUntil(30_000) { works(Work.SYNC_NOW).let { w -> w.isNotEmpty() && w.all { it.state == WorkInfo.State.SUCCEEDED } } }
            assertFalse("自分の通知で取得した", runBlocking { "milk" in context.graph.store.current().todos })

            receiveNotification(sender = "papa-device")
            compose.waitUntil(40_000) { exists(row("Buy milk")) }
        }
    }

    /** 猶予期間の中で続けて操作しても、待っている通知は1つだけで、最後まで進む */
    @Test
    fun operationsWithinTheGracePeriodAreNotifiedOnce() {
        with(app) {
            signInAndCreateFamily()
            addTodo("Buy milk")
            val first = waitingNotification()
            compose.onNode(button(R.string.important_off, "Buy milk")).performClick()
            compose.waitUntil(5_000) { exists(button(R.string.important_on, "Buy milk")) }
            compose.waitUntil(5_000) { works(Work.NOTIFY).any { !it.state.isFinished && it.id != first.id } }

            val last = waitingNotification()
            assertNotEquals(first.id, last.id)
            assertEquals(Limits.MAX_GRACE_SECONDS * 1000L, last.initialDelayMillis)
            compose.waitUntil(40_000) { works(Work.NOTIFY).single().let { it.id == last.id && it.state == WorkInfo.State.SUCCEEDED } }
            assertEquals(emptyMap<String, Set<String>>(), runBlocking { context.graph.store.current().pending })
        }
    }

    private fun works(name: String): List<WorkInfo> = WorkManager.getInstance(app.context).getWorkInfosForUniqueWork(name).get()

    private fun waitingNotification(): WorkInfo {
        compose.waitUntil(5_000) { works(Work.NOTIFY).any { !it.state.isFinished } }
        return works(Work.NOTIFY).single { !it.state.isFinished }
    }
}

package jp.yoh.android.familytodo.e2e

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import androidx.work.WorkManager
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.sync.Work
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 更新通知の E2E（設計書11章・12章）。FCM の配信そのものは手動チェックリスト、通知を1回にまとめることは NotifyWorkTest。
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
            // 家族を作ったときの取得が終わってから始める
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

    private fun works(name: String): List<WorkInfo> = WorkManager.getInstance(app.context).getWorkInfosForUniqueWork(name).get()
}

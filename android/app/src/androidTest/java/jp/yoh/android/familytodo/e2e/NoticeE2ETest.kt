package jp.yoh.android.familytodo.e2e

import android.app.Notification
import android.app.NotificationManager
import android.service.notification.StatusBarNotification
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import java.time.LocalDate
import java.time.ZoneId
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.notice.DueReminder
import jp.yoh.android.familytodo.notice.Notifier
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * お知らせの E2E（設計書9章）。出すかどうかの場合分けは単体テスト NoticesTest。
 * 実行方法は FamilyTodoE2ETest と同じ
 */
@RunWith(AndroidJUnit4::class)
class NoticeE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)

    @Before
    fun setUp() {
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    /** 家族が自分を割当者にすると、更新通知を受けたあとにお知らせが出て、タップで編集シートが開く */
    @Test
    fun assignmentByTheFamilyIsNoticed() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val papa = addFamilyMember("パパ")
            tapRefresh()
            compose.waitUntil(30_000) { runBlocking { papa.uid in context.graph.store.current().memberUids } }

            Backend.addTodoAs(papa, familyId, defaultCategoryId(familyId), "milk", "Buy milk", assigneeUid = uid())
            Backend.addTodoAs(papa, familyId, defaultCategoryId(familyId), "bread", "Buy bread")
            receiveNotification(sender = "papa-device")

            compose.waitUntil(40_000) { notices(Notifier.CHANNEL_ASSIGNED).isNotEmpty() }
            val notice = notices(Notifier.CHANNEL_ASSIGNED).single().notification
            assertEquals("Buy milk", notice.text(Notification.EXTRA_TEXT))
            notice.contentIntent.send()
            compose.waitUntil("編集シートが開く", 15_000) { exists(hasText(s(R.string.delete))) }
        }
    }

    /** 時刻を過ぎると期限のお知らせが1回だけ出て、次のアラームが登録される。複数件ならタップで「自分の担当」の一覧に戻る */
    @Test
    fun dueTodosAreNoticedOnceADay() {
        with(app) {
            signInAndCreateFamily()
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val afterHour = today.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            runBlocking {
                context.graph.store.update { st ->
                    val due = listOf("Milk", "Bread").map {
                        TodoItem(id = it, categoryId = st.categories.keys.first(), title = it, dueDate = today.toString())
                    }
                    st.copy(todos = st.todos + due.associateBy { it.id }, dueCheckedOn = today.minusDays(1).toString())
                }
                DueReminder.run(context, afterHour, zone)
            }
            compose.waitUntil(5_000) { notices(Notifier.CHANNEL_DUE).isNotEmpty() }
            val notice = notices(Notifier.CHANNEL_DUE).single().notification
            assertEquals(s(R.string.notice_due_title, 2), notice.text(Notification.EXTRA_TITLE))
            assertTrue("アラームが登録されていない", "DueReminderReceiver" in device.executeShellCommand("dumpsys alarm"))

            openSettings()
            notice.contentIntent.send()
            compose.waitUntil(10_000) { exists(tab(s(R.string.target_mine)) and isSelected()) }

            manager.cancelAll()
            compose.waitUntil(5_000) { notices(Notifier.CHANNEL_DUE).isEmpty() }
            runBlocking { DueReminder.run(context, afterHour + 60_000, zone) }
            compose.waitForIdle()
            Thread.sleep(1_000) // 出ないことを確かめるので、出るはずの時間だけ待つ
            assertTrue("同じ日に2回出た", notices(Notifier.CHANNEL_DUE).isEmpty())
        }
    }

    /** 設定画面での切り替えと時刻は端末に保存される */
    @Test
    fun noticeSettingsAreSaved() {
        with(app) {
            signInAndCreateFamily()
            openSettings()
            compose.onNodeWithText(s(R.string.advanced)).performScrollTo().performClick()
            setSlider(s(R.string.notice_due_hour, 8), 20f)
            compose.waitUntil(5_000) { settings().dueNoticeHour == 20 }
            compose.onNodeWithText(s(R.string.notice_due)).performScrollTo().performClick()
            compose.waitUntil(5_000) { !settings().dueNotice && !exists(hasText(s(R.string.notice_due_hour, 20))) }
            compose.onNodeWithText(s(R.string.notice_assigned)).performScrollTo().performClick()
            compose.waitUntil(5_000) { !settings().assignedNotice }
        }
    }

    private val manager get() = app.context.getSystemService(NotificationManager::class.java)

    private fun settings() = runBlocking { app.context.graph.store.current().settings }

    private fun notices(channel: String): List<StatusBarNotification> =
        manager.activeNotifications.filter { it.notification.channelId == channel }

    private fun Notification.text(key: String) = extras.getCharSequence(key).toString()
}

/** 通知の許可を求める画面（設計書9章）。ほかの E2E は先に許可しておくので、ここだけ許可せずに始める */
@RunWith(AndroidJUnit4::class)
class NoticePermissionE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose, grantNotices = false)

    @Before
    fun setUp() {
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    /** 一覧を初めて開くと許可を求め、断ると設定画面に案内が出る */
    @Test
    fun deniedPermissionIsShownInSettings() {
        with(app) {
            signIn()
            compose.onNodeWithText(s(R.string.setup_create)).performClick()
            // 待つあいだも画面の処理が進むよう、device.wait ではなく compose で待つ
            val deny = By.res("com.android.permissioncontroller", "permission_deny_button")
            compose.waitUntil("許可を求める", 30_000) { device.hasObject(deny) }
            device.findObject(deny).click()
            compose.waitUntil("画面が閉じる", 10_000) { !device.hasObject(deny) }
            openSettings()
            compose.onNodeWithText(s(R.string.advanced)).performScrollTo().performClick()
            compose.onNodeWithText(s(R.string.notice_not_permitted)).performScrollTo()
        }
    }
}

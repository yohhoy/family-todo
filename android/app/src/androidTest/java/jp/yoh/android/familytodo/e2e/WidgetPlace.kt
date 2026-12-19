package jp.yoh.android.familytodo.e2e

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.PowerManager
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.ColorInt
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import androidx.work.WorkInfo
import androidx.work.WorkManager
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.sync.Work
import jp.yoh.android.familytodo.widget.TodoWidgetReceiver
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue

/**
 * E2E とスクリーンショットで共有する、ウィジェットの置き場。テスト自身がホームアプリの代わり（AppWidgetHost）になり、
 * OS を通して描かれた本物のウィジェットを MainActivity の画面に出す。
 */
class WidgetPlace(
    private val compose: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>,
    private val app: AppDriver,
) {
    private val manager get() = AppWidgetManager.getInstance(app.context)
    private val provider get() = ComponentName(app.context, TodoWidgetReceiver::class.java)
    private val density get() = app.context.resources.displayMetrics.density
    private var host: AppWidgetHost? = null
    lateinit var view: AppWidgetHostView
        private set

    /** 登録内容にある最小の大きさ（dp） */
    val minSize: SizeF
        get() {
            val info = manager.getInstalledProvidersForPackage(app.context.packageName, null).first { it.provider == provider }
            return SizeF(info.minResizeWidth / density, info.minResizeHeight / density)
        }

    /** MainActivity の画面をウィジェット1つに置き換える。前に置いたものは外す。appWidgetId を返す */
    fun place(target: ViewTarget, widthDp: Float = 320f, heightDp: Float = 400f, @ColorInt background: Int = Color.TRANSPARENT): Int {
        val context = app.context
        removeAll()
        app.device.executeShellCommand("appwidget grantbind --package ${context.packageName} --user 0")
        host = AppWidgetHost(context, 1)
        val id = addHidden(target)
        show(id, widthDp, heightDp, background)
        return id
    }

    /** 画面に出さずに、もう1つ置く（place のあとで使う）。appWidgetId を返す */
    fun addHidden(target: ViewTarget): Int {
        val id = host!!.allocateAppWidgetId()
        assertTrue("ウィジェットを置けない", manager.bindAppWidgetIdIfAllowed(id, provider))
        runBlocking { app.context.graph.repo.setWidgetTarget(id, target) }
        return id
    }

    /** 置いてあるウィジェットを、MainActivity の画面に出す */
    fun show(id: Int, widthDp: Float = 320f, heightDp: Float = 400f, @ColorInt background: Int = Color.TRANSPARENT) {
        compose.activityRule.scenario.onActivity { activity ->
            host!!.startListening()
            view = host!!.createView(activity, id, manager.getAppWidgetInfo(id))
            activity.setContentView(
                FrameLayout(activity).apply {
                    fitsSystemWindows = true
                    setBackgroundColor(background)
                    addView(view)
                },
            )
        }
        resize(widthDp, heightDp)
        find(By.desc(app.s(R.string.refresh)))
    }

    fun resize(widthDp: Float, heightDp: Float) {
        compose.activityRule.scenario.onActivity {
            view.layoutParams = FrameLayout.LayoutParams((widthDp * density).toInt(), (heightDp * density).toInt())
            view.updateAppWidgetSize(Bundle(), listOf(SizeF(widthDp, heightDp)))
        }
    }

    /** 後ろの色（壁紙の代わり）を変える */
    fun setBackground(@ColorInt color: Int) = compose.activityRule.scenario.onActivity { (view.parent as View).setBackgroundColor(color) }

    /**
     * 配色の切り替えのあとのホームアプリと同じく、届いている内容から表示だけを作り直す。
     * アプリの側は描き直さないので、端末側だけで色が変わるかを確かめられる
     */
    fun recreateView(night: Boolean) {
        val id = view.appWidgetId
        compose.activityRule.scenario.onActivity { activity ->
            val config = Configuration(activity.resources.configuration)
            config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            val parent = view.parent as ViewGroup
            val params = view.layoutParams
            parent.removeView(view)
            view = host!!.createView(activity.createConfigurationContext(config), id, manager.getAppWidgetInfo(id))
            parent.addView(view, params)
        }
    }

    /**
     * Glance の描画の処理が終わるのを待つ。残っている間は、保存した値の変化を自分で見つけて描き直すので、
     * ほかのきっかけ（定期の作業、設定）での描き直しを確かめる前に呼ぶ。
     *
     * ふだんは約45秒で終わる。端末を軽い待機状態にすると、夜中と同じく、Glance が5秒で時間切れにする。
     * WorkManager で取り消して縮めない（取り消すとウィジェットが更新され、描き直しのきっかけが無くても通ってしまう）
     */
    fun awaitDrawingFinished() {
        val power = app.context.getSystemService(PowerManager::class.java)
        val works = WorkManager.getInstance(app.context)
        // 操作から猶予期間のあとに動く通知の作業も描き直すので、先に終わらせる
        Backend.await(timeoutMs = 30_000, what = "通知の作業の終わり") {
            true.takeIf { works.getWorkInfosForUniqueWork(Work.NOTIFY).get().all { it.state.isFinished } }
        }
        try {
            val reply = app.device.executeShellCommand("cmd deviceidle force-idle light")
            Backend.await(what = "待機状態に入る（$reply）") { true.takeIf { power.isDeviceLightIdleMode } }
            Backend.await(timeoutMs = 120_000, what = "描画の処理の終わり") {
                true.takeIf { works.getWorkInfosByTag("androidx.glance.session.SessionWorker").get().none { it.state == WorkInfo.State.RUNNING } }
            }
        } finally {
            app.device.executeShellCommand("cmd deviceidle unforce")
        }
        Backend.await(what = "待機状態から戻る") { true.takeIf { !power.isDeviceLightIdleMode } }
    }

    /** ホーム画面から外したことにする */
    fun remove(appWidgetId: Int) = host!!.deleteAppWidgetId(appWidgetId)

    fun removeAll() {
        host?.deleteHost()
        host = null
    }

    fun find(selector: BySelector): UiObject2 =
        app.device.wait(Until.findObject(selector), WAIT_MS) ?: throw AssertionError("見つからない: $selector")

    companion object {
        const val WAIT_MS = 15_000L
    }
}

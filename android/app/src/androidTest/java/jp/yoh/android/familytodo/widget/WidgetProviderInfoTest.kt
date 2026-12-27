package jp.yoh.android.familytodo.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.os.SystemClock
import android.util.TypedValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * OS に登録されたウィジェットの設定（設計書5章）。
 * 大きさは縦横とも自由に変えられ、上限はない。最小は4×2マス（見出しとTODO1〜2行）。
 * サーバーを使わないので、エミュレータ向けのビルドでなくても動く。
 */
@RunWith(AndroidJUnit4::class)
class WidgetProviderInfoTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun info(): AppWidgetProviderInfo {
        val providers = AppWidgetManager.getInstance(context).getInstalledProvidersForPackage(context.packageName, null)
        val info = providers.firstOrNull { it.provider.className == TodoWidgetReceiver::class.java.name }
        assertNotNull("ウィジェットが登録されていない", info)
        return info!!
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    @Test
    fun resizableInBothDirectionsWithoutUpperLimit() {
        val info = info()
        assertEquals(AppWidgetProviderInfo.RESIZE_BOTH, info.resizeMode and AppWidgetProviderInfo.RESIZE_BOTH)
        // 0 は上限なし
        assertEquals(0, info.maxResizeWidth)
        assertEquals(0, info.maxResizeHeight)
    }

    @Test
    fun smallestSizeIsFourByTwo() {
        val info = info()
        assertEquals(4, info.targetCellWidth)
        assertEquals(2, info.targetCellHeight)
        // 最小は置いたときの大きさと同じ（それより小さくはできない）
        assertTrue(kotlin.math.abs(info.minResizeWidth - dp(250f)) <= 1)
        assertTrue(kotlin.math.abs(info.minResizeHeight - dp(110f)) <= 1)
        assertEquals(info.minWidth, info.minResizeWidth)
        assertEquals(info.minHeight, info.minResizeHeight)
    }

    @Test
    fun choosesTargetWhenPlacedAndCanChangeItLater() {
        val info = info()
        assertNotNull("置くときに表示対象を選ぶ画面がない", info.configure)
        assertTrue(info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0)
        assertTrue(info.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0)
    }

    /**
     * 選択画面の見本が OS に登録される（設計書15章）。
     * テストのたびにアプリのデータと一緒に見本も消え、登録し直すうちに OS の回数制限にかかるので、確かめる間だけ制限を緩める
     */
    @Test
    fun previewIsRegistered() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val limit = "systemui generated_preview_api_max_calls_per_interval"
        val before = device.executeShellCommand("device_config get $limit").trim()
        device.executeShellCommand("device_config put $limit 1000")
        try {
            val home = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
            val deadline = SystemClock.elapsedRealtime() + 15_000
            // アプリを入れた直後の登録は、OS の更新処理で消えることがあるので、出るまで繰り返す
            while (info().generatedPreviewCategories and home == 0 && SystemClock.elapsedRealtime() < deadline) {
                runBlocking { WidgetPreview.register(context) }
                SystemClock.sleep(500)
            }
            assertNotNull("見本が登録されていない", AppWidgetManager.getInstance(context).getWidgetPreview(info().provider, null, home))
        } finally {
            device.executeShellCommand(if (before == "null") "device_config delete $limit" else "device_config put $limit $before")
        }
    }
}

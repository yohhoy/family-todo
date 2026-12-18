package jp.yoh.android.familytodo.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.util.TypedValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * OS に登録されたウィジェットの設定（設計書5章）。
 * 大きさは縦横とも自由に変えられ、上限はない。最小は3×2マス（ヘッダーとTODO1〜2行）。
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
    fun smallestSizeIsThreeByTwo() {
        val info = info()
        assertEquals(3, info.targetCellWidth)
        assertEquals(2, info.targetCellHeight)
        // 最小は置いたときの大きさと同じ（それより小さくはできない）
        assertTrue(kotlin.math.abs(info.minResizeWidth - dp(180f)) <= 1)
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
}

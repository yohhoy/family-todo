package jp.yoh.android.familytodo.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.graph
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ウィジェットの背景の透過度の E2E（設計書5章・15章）。OS を通して描かれたウィジェットを黒と白の上に置き、
 * 画面の色の差から、どれだけ透けているかを測る。実行方法は FamilyTodoE2ETest と同じ
 */
@RunWith(AndroidJUnit4::class)
class WidgetTransparencyE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)
    private val widgets = WidgetPlace(compose, app)

    @Before
    fun setUp() {
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    @After
    fun tearDown() {
        if (!BuildConfig.USE_FIREBASE_EMULATORS) return
        widgets.removeAll()
    }

    /**
     * 背景だけが、選んだ割合で透ける。角は丸いまま。ライトとダークの切り替えには、
     * アプリが描き直さなくても、背景と文字がそろって追従する
     */
    @Test
    fun onlyTheBackgroundIsTransparentInLightAndDark() {
        app.signInAndCreateFamily()
        widgets.place(ViewTarget.Mine)
        for (percent in listOf(0, 80)) {
            runBlocking { app.context.graph.repo.setWidgetTransparency(percent) }
            for (night in listOf(false, true)) {
                val name = "透過度 $percent%、${if (night) "ダーク" else "ライト"}"
                widgets.recreateView(night)
                Backend.await(what = name) { true.takeIf { abs(transparencyAt(CENTER, BOTTOM) - percent) <= 2 } }
                assertEquals("$name: 角の内側", percent.toFloat(), transparencyAt(INSIDE_CORNER, INSIDE_CORNER), 2f)
                assertEquals("$name: 見出しの下地", minOf(percent, 30).toFloat(), transparencyAt(CENTER, IN_HEADER), 2f)
                assertEquals("$name: 角の外側は背景がない", 100f, transparencyAt(1f, 1f), 2f)

                widgets.setBackground(Color.BLACK)
                val system = if (night) android.R.color.system_accent2_800 else android.R.color.system_accent2_50
                val expected = Color.green(app.context.getColor(system)) * (100 - percent) / 100f
                assertEquals("$name: 背景の色", expected, greenAt(screen(), CENTER, BOTTOM).toFloat(), 3f)
                assertForegroundIsOpaque(name, night)
            }
        }

        // サインインの案内も同じ透過度にする
        runBlocking { app.context.graph.store.update { it.copy(familyId = null) } }
        widgets.find(By.text(app.s(R.string.widget_sign_in)))
        assertEquals("サインインの案内", 80f, transparencyAt(CENTER, BOTTOM), 2f)
    }

    /** 詳細設定のスライダーで変えると、置いてあるすべてのウィジェットに反映され、透かしてもボタンは押せる */
    @Test
    fun sliderAppliesToAllWidgets() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = defaultCategoryId(familyId)
            runBlocking { context.graph.repo.setGraceSeconds(0) } // 追加の通知の作業を待たせない
            addTodo("Buy milk")
            val ids = listOf(widgets.place(ViewTarget.OfCategory(categoryId)), widgets.addHidden(ViewTarget.Mine))
            compose.activityRule.scenario.recreate() // 置き場からアプリの画面に戻す
            compose.waitUntil(WidgetPlace.WAIT_MS) { runCatching { exists(tab(s(R.string.target_mine))) }.getOrDefault(false) }
            openTab(defaultCategoryName(familyId)) // 置き場に替えたときに、選んだタブは失われている
            compose.waitUntil(5_000) { exists(row("Buy milk")) }
            openSettings()
            compose.onNodeWithText(s(R.string.advanced)).performScrollTo().performClick()

            widgets.awaitDrawingFinished() // 設定からの描き直しを確かめるため
            setSlider(s(R.string.widget_transparency, 0), 40f)
            compose.waitUntil(5_000) { exists(hasText(s(R.string.widget_transparency, 40))) }
            compose.waitUntil(5_000) { runBlocking { context.graph.store.current().settings.widgetTransparency } == 40 }

            for (id in ids.reversed()) {
                widgets.show(id)
                Backend.await(what = "ウィジェット $id への反映") { true.takeIf { abs(transparencyAt(CENTER, BOTTOM) - 40) <= 2 } }
            }
            widgets.find(By.desc(s(R.string.mark_done))).click()
            widgets.find(By.desc(s(R.string.mark_undone)))
        }
    }

    /** 文字とアイコンは透けず、文字の色は背景の明暗に合う */
    private fun assertForegroundIsOpaque(name: String, night: Boolean) {
        compose.activityRule.scenario.onActivity {
            val texts = allViews(widgets.view).filterIsInstance<TextView>().filter { it.text.isNotEmpty() }.toList()
            val icons = allViews(widgets.view).filterIsInstance<ImageView>().filter { it.contentDescription != null }.toList()
            assertTrue("$name: 文字とアイコンがある", texts.isNotEmpty() && icons.isNotEmpty())
            for (t in texts) {
                assertEquals("$name: 「${t.text}」", 255, Color.alpha(t.currentTextColor))
                assertEquals("$name: 「${t.text}」は明るい色", night, Color.luminance(t.currentTextColor) > 0.4f)
            }
            for (i in icons) assertEquals("$name: ${i.contentDescription}", 255, i.imageAlpha)
            for (v in texts + icons) assertEquals("$name: 部品の不透明度", 1f, v.alpha, 0f)
        }
    }

    /** その点で、後ろがどれだけ（%）透けて見えるか */
    private fun transparencyAt(x: Float, y: Float): Float {
        widgets.setBackground(Color.BLACK)
        val black = greenAt(screen(), x, y)
        widgets.setBackground(Color.WHITE)
        return (greenAt(screen(), x, y) - black) * 100 / 255f
    }

    /** ウィジェットの左上から x, y（dp。負の数は右下から）の点の、緑の値 */
    private fun greenAt(bitmap: Bitmap, x: Float, y: Float): Int {
        val at = IntArray(2)
        lateinit var content: View // 置き場が付ける余白を除いた、ウィジェットそのもの
        compose.activityRule.scenario.onActivity { content = widgets.view.getChildAt(0).also { it.getLocationOnScreen(at) } }
        val density = app.context.resources.displayMetrics.density
        fun px(dp: Float, size: Int) = (if (dp < 0) size + dp * density else dp * density).toInt()
        return Color.green(bitmap.getPixel(at[0] + px(x, content.width), at[1] + px(y, content.height)))
    }

    private fun screen(): Bitmap {
        app.device.waitForIdle()
        Thread.sleep(200) // 変えた色が画面に出るまで
        return InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()!!
    }

    private fun allViews(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(allViews(v.getChildAt(i)))
    }

    private companion object {
        /** ウィジェットの下の中央。一覧が短ければ何も描かれない */
        const val CENTER = 152f
        const val BOTTOM = -24f
        /** 見出しの上の端の近く。横の中央（CENTER）なら、文字もボタンもない */
        const val IN_HEADER = 12f
        /** 角丸（16dp）の内側にぎりぎり入る点 */
        const val INSIDE_CORNER = 7f
    }
}

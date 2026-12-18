package jp.yoh.android.familytodo.ui

import android.content.res.Configuration
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.TodoItem
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 一覧の行の色。画面には MainActivity を借り、中身を行だけに差し替える */
@RunWith(AndroidJUnit4::class)
class TodoRowViewTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    /** 重要の星は、ライトとダークで色を変える（設計書7章。ウィジェットと同じ色） */
    @Test
    fun starFollowsTheTheme() {
        assertEquals("ライト", setOf(AppColors.StarLight), starColors(dark = false))
        assertEquals("ダーク", setOf(AppColors.StarDark), starColors(dark = true))
    }

    /** 描かれた星に含まれる、星用の色 */
    private fun starColors(dark: Boolean): Set<Color> {
        val todo = TodoItem(id = "t", categoryId = "c", title = "牛乳", important = true)
        compose.activity.runOnUiThread {
            compose.activity.setContent {
                val night = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                val config = Configuration(LocalConfiguration.current).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                }
                CompositionLocalProvider(LocalConfiguration provides config) {
                    FamilyTodoTheme {
                        Surface { TodoRowView(todo, LocalState(), LocalDate.of(2026, 12, 18), true, {}, {}, {}) }
                    }
                }
            }
        }
        compose.waitForIdle()
        val star = compose.onNodeWithContentDescription(compose.activity.getString(R.string.important_on))
        val pixels = star.captureToImage().toPixelMap()
        val found = buildSet {
            for (x in 0 until pixels.width) for (y in 0 until pixels.height) add(pixels[x, y])
        }
        return setOf(AppColors.StarLight, AppColors.StarDark).intersect(found)
    }
}

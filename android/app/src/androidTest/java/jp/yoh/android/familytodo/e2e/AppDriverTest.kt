package jp.yoh.android.familytodo.e2e

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import jp.yoh.android.familytodo.MainActivity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 画面を待つための確かめ方が、画面の切り替え中（Compose の画面が1つも無い間）に落ちず、誤って通りもしないこと */
@RunWith(AndroidJUnit4::class)
class AppDriverTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun neitherExistsNorAbsentWhileThereIsNoScreen() {
        val app = AppDriver(compose)
        val missing = hasText("どの画面にも無い文字")
        fun checkNoScreen() {
            assertFalse("画面が無いのに出ている", app.exists(isRoot()))
            assertFalse("画面が無いのに消えたとみなした", app.absent(missing))
        }

        checkNoScreen()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(15_000) { app.exists(isRoot()) }
            assertFalse(app.absent(isRoot()))
            assertFalse(app.exists(missing))
            assertTrue(app.absent(missing))
        }
        checkNoScreen()
    }
}

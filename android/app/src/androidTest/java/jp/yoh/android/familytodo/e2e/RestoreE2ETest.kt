package jp.yoh.android.familytodo.e2e

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.graph
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 裏にいる間に OS がプロセスを終了させ、あとで戻ってきたときの E2E。実行方法は FamilyTodoE2ETest と同じ */
@RunWith(AndroidJUnit4::class)
class RestoreE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)

    @Before
    fun setUp() {
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    /** 戻ってきたときも、起動時と同じように家族の変更を取得する（更新ボタンも通知も使わない） */
    @Test
    fun returningAfterProcessDeathFetchesFamilyChanges() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = Backend.list("families/$familyId/categories").keys.single()
            Backend.addTodoAs(appUser(), familyId, categoryId, "milk", "Buy milk")

            restoreWithNewViewModel()
            compose.waitUntil(30_000) { exists(row("Buy milk")) }
        }
    }

    /** 家族を探している途中で終了していても、戻ってきたら探し直し、参加画面に留まらない */
    @Test
    fun returningBeforeTheFamilyIsKnownFindsItAgain() {
        with(app) {
            signInAndCreateFamily()
            runBlocking { context.graph.store.update { it.copy(familyId = null) } }
            compose.waitUntil(5_000) { exists(hasText(s(R.string.setup_create))) }

            restoreWithNewViewModel()
            compose.waitUntil(30_000) { exists(hasContentDescription(s(R.string.add))) }
        }
    }

    /**
     * プロセスの終了からの復元と同じく、保存された状態はあるが ViewModel は新しい、という形で画面を作り直す。
     * 本当に終了させるとテストも止まるので、ViewModel だけを捨てる。recreate() だけでは ViewModel が残る
     */
    private fun restoreWithNewViewModel() {
        compose.activityRule.scenario.onActivity { it.viewModelStore.clear() }
        compose.activityRule.scenario.recreate()
    }
}

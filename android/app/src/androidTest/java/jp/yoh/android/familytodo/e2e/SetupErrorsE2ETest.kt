package jp.yoh.android.familytodo.e2e

import androidx.annotation.StringRes
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.ApiException
import jp.yoh.android.familytodo.data.WorkersApi
import jp.yoh.android.familytodo.graph
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 家族の作成と参加を断られたときの表示の E2E（設計書2章・12章）。実行方法は FamilyTodoE2ETest と同じ */
@RunWith(AndroidJUnit4::class)
class SetupErrorsE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)

    @Before
    fun setUp() {
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    /** 許可外のアカウントでの作成と、使えない招待コードは、理由を出して断る。そのあと正しいコードで参加できる */
    @Test
    fun refusalsAreExplainedAndCanBeRetried() {
        with(app) {
            val parent = Backend.signInWithGoogle("parent@example.com")
            val familyId = Backend.worker("/families/create", parent, JSONObject().put("nickname", "ママ")).getString("familyId")
            val categoryId = Backend.list("families/$familyId/categories").keys.single()
            Backend.addTodoAs(parent, familyId, categoryId, "milk", "Buy milk")
            fun invite() = Backend.worker("/invite", parent, JSONObject()).getString("code")
            val used = invite()
            Backend.worker("/join", Backend.signUp("papa@example.com"), JSONObject().put("code", used).put("nickname", "パパ"))
            val expired = invite().also { Backend.expireInvite(it) }

            signIn("child@example.com")
            compose.onNode(hasText(s(R.string.setup_nickname)) and hasSetTextAction()).performTextReplacement("ぼく")
            press(R.string.setup_create)
            awaitMessage(R.string.error_not_allowed)

            for ((code, message) in listOf(
                "ABC" to R.string.error_invalid_code,
                used to R.string.error_code_used,
                expired to R.string.error_code_expired,
            )) {
                enterCode(code)
                press(R.string.setup_join)
                awaitMessage(message)
            }

            enterCode(invite())
            press(R.string.setup_join)
            compose.waitUntil(30_000) { exists(row("Buy milk")) }
        }
    }

    /** Worker につながらないときは offline になる（「オフラインのため実行できません」を出すための印） */
    @Test
    fun unreachableWorkerIsReportedAsOffline() {
        with(app) {
            signIn()
            val api = WorkersApi("http://127.0.0.1:1", context.graph.auth)
            val e = assertThrows(ApiException::class.java) { runBlocking { api.invite() } }
            assertEquals("offline", e.code)
            assertEquals(0, e.status)
        }
    }

    private fun AppDriver.enterCode(code: String) =
        compose.onNode(hasText(s(R.string.setup_code)) and hasSetTextAction()).performTextReplacement(code)

    private fun AppDriver.press(@StringRes button: Int) {
        compose.waitUntil(5_000) { exists(hasText(s(button)) and isEnabled()) }
        compose.onNodeWithText(s(button)).performScrollTo().performClick()
    }

    /** 下に短く出る文を待つ。次の操作のボタンに重ならないよう、消えるまで待つ */
    private fun AppDriver.awaitMessage(@StringRes message: Int) {
        compose.waitUntil(15_000) { exists(hasText(s(message))) }
        compose.waitUntil(15_000) { !exists(hasText(s(message))) }
    }
}

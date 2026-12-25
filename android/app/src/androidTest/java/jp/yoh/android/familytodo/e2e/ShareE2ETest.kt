package jp.yoh.android.familytodo.e2e

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 他のアプリからの共有（設計書6章）。タイトルとメモの分け方は SharedTextTest。実行方法は FamilyTodoE2ETest と同じ */
@RunWith(AndroidJUnit4::class)
class ShareE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)

    @Before
    fun setUp() {
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    /** 共有された内容が入ったシートで、カテゴリを選び直し、重要マークを付けて登録する。閉じただけなら登録しない */
    @Test
    fun sharedTextIsAddedToTheChosenCategory() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val initial = defaultCategoryName(familyId)
            val (otherId, other) = Backend.list("families/$familyId/categories").entries
                .first { it.key != defaultCategoryId(familyId) }.let { it.key to it.value["name"] as String }
            openTab(other) // カテゴリが端末に届くのを待つ
            openTab(initial)
            val title = hasText(s(R.string.title_hint)) and hasSetTextAction()

            share(subject = null, text = "Not added")
            awaitCompose { exists(title and hasText("Not added")) }
            // キーボードは出ていないので、1回の「戻る」で閉じる
            device.pressBack()
            awaitCompose { !exists(title) }

            val toasts = collectToasts()
            share(subject = "Curry", text = "https://example.com/curry")
            awaitCompose { exists(title and hasText("Curry")) }
            assertEquals(true, exists(hasText(s(R.string.note_hint)) and hasSetTextAction() and hasText("https://example.com/curry")))
            compose.onNode(hasText(initial) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
            val choice = hasText(other) and hasClickAction() and hasAnyAncestor(isPopup())
            compose.waitUntil(5_000) { exists(choice) }
            compose.onNode(choice).performClick()
            compose.waitUntil(5_000) { exists(hasText(other) and hasClickAction() and hasAnyAncestor(isDialog())) }
            compose.onNode(hasText(s(R.string.important)) and hasClickAction() and hasAnyAncestor(isDialog())).performScrollTo().performClick()
            compose.onNode(hasText(s(R.string.add)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()

            val todo = Backend.await(what = "共有した TODO の保存") { Backend.list("families/$familyId/todos").values.singleOrNull() }
            assertEquals("Curry", todo["title"])
            assertEquals("https://example.com/curry", todo["note"])
            assertEquals(otherId, todo["categoryId"])
            assertEquals(null, todo["assigneeUid"])
            assertEquals(true, todo["important"])
            awaitCompose { s(R.string.share_added) in toasts && !exists(title) }
        }
    }

    /** URL だけを共有すると、タイトルは空でキーボードが出て、入れれば登録できる。URL はメモに入る */
    @Test
    fun aUrlAloneAsksForTheTitle() {
        with(app) {
            val familyId = signInAndCreateFamily()
            share(subject = null, text = "https://example.com/curry")
            awaitCompose { exists(hasText(s(R.string.note_hint)) and hasSetTextAction() and hasText("https://example.com/curry")) }
            submitAddSheet("Curry") // キーボードが出るまで待ってから、空のタイトル欄に入れる
            val todo = Backend.await(what = "共有した TODO の保存") { Backend.list("families/$familyId/todos").values.singleOrNull() }
            assertEquals("Curry", todo["title"])
            assertEquals("https://example.com/curry", todo["note"])
        }
    }

    /** サインインする前に共有すると、シートを出さずに案内する */
    @Test
    fun sharingBeforeSigningInOpensTheApp() {
        with(app) {
            compose.waitUntil(15_000) { exists(hasText(AppDriver.EMULATOR_SIGN_IN)) }
            val toasts = collectToasts()
            share(subject = null, text = "Buy milk")
            compose.waitUntil(15_000) { s(R.string.share_needs_family) in toasts }
            awaitCompose { exists(hasText(AppDriver.EMULATOR_SIGN_IN)) }
            assertEquals(false, exists(hasText(s(R.string.title_hint))))
        }
    }

    /** 画面が切り替わる途中は、Compose の画面が1つも無い瞬間があり、探すと例外になるので、出るまで待つ */
    private fun awaitCompose(condition: () -> Boolean) =
        compose.waitUntil(15_000) { runCatching(condition).getOrDefault(false) }
}

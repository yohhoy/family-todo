package jp.yoh.android.familytodo.e2e

import android.content.res.Configuration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.ui.AppViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 端末の使い方の違い（画面の回転、大きな文字、読み上げ）の E2E。実行方法は FamilyTodoE2ETest と同じ */
@RunWith(AndroidJUnit4::class)
class DisplayE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)

    @Before
    fun setUp() {
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    @After
    fun restoreDevice() {
        app.setFontScale(1f)
        app.device.setOrientationNatural()
        app.device.unfreezeRotation()
    }

    /** 編集シートの入力は回転しても残り、閉じるまで保存しない（設計書3章） */
    @Test
    fun rotatingKeepsTheEditSheetAndSavesOnlyWhenClosed() {
        with(app) {
            val familyId = signInAndCreateFamily()
            addTodo("Buy milk")
            compose.onNode(row("Buy milk")).performClick()
            val note = hasText(s(R.string.note_hint)) and hasSetTextAction()
            compose.waitUntil(5_000) { exists(note) }
            compose.onNode(note).performTextInput("2 bottles")
            compose.onNode(hasText(s(R.string.important)) and hasClickAction()).performClick()
            // 「重要」だけが保存されずに失敗したことがある。押せていないのか、回転で消えたのかを見分ける
            val important = hasText(s(R.string.important)) and isSelected()
            assertTrue("回転の前に「重要」が選ばれている", exists(important))

            rotate()
            compose.waitUntil(10_000) { exists(note and hasText("2 bottles")) }
            assertTrue("回転の後も「重要」が選ばれている", exists(important))
            assertEquals("回転では保存しない", "", runBlocking { context.graph.store.current().todos.values.single().note })
            reach(s(R.string.delete))

            closeSheet()
            Backend.await(what = "編集の保存") {
                Backend.list("families/$familyId/todos").values.single().takeIf { it["note"] == "2 bottles" && it["important"] == true }
            }
        }
    }

    /** 追加シートの入力は回転しても残り、横向きでも登録できる（設計書6章） */
    @Test
    fun rotatingKeepsTheAddSheet() {
        with(app) {
            signInAndCreateFamily()
            compose.onNodeWithContentDescription(s(R.string.add)).performClick()
            val title = hasText(s(R.string.title_hint)) and hasSetTextAction()
            compose.waitUntil(5_000) { exists(title) }
            compose.onNode(title).performTextInput("Buy milk")

            rotate()
            compose.waitUntil(10_000) { exists(title and hasText("Buy milk")) }
            reach(s(R.string.add))
            compose.onNode(hasText(s(R.string.add)) and hasClickAction()).performClick()
            compose.waitUntil(5_000) { !exists(title) && exists(row("Buy milk")) }
        }
    }

    /** カテゴリの追加のダイアログは回転しても入力ごと残り、そのまま追加できる */
    @Test
    fun rotatingKeepsTheAddCategoryDialog() {
        with(app) {
            val familyId = signInAndCreateFamily()
            openSettings()
            compose.onNodeWithText(s(R.string.category_add)).performScrollTo().performClick()
            compose.waitUntil(5_000) { exists(hasSetTextAction()) }
            compose.onNode(hasSetTextAction()).performTextInput("School")

            rotate()
            compose.waitUntil(10_000) { exists(hasSetTextAction() and hasText("School")) }
            compose.onNodeWithText(s(R.string.ok)).performClick()
            Backend.await(what = "カテゴリの追加") {
                Backend.list("families/$familyId/categories").values.firstOrNull { it["name"] == "School" }
            }
        }
    }

    /** カテゴリの名前変更のダイアログは回転しても入力ごと残り、開いたカテゴリの名前が変わる */
    @Test
    fun rotatingKeepsTheRenameCategoryDialog() {
        with(app) {
            val familyId = signInWithSchoolCategory()
            openSettings()
            categoryButton(R.string.category_rename, "School").performScrollTo().performClick()
            compose.waitUntil(5_000) { exists(hasSetTextAction()) }
            compose.onNode(hasSetTextAction()).performTextReplacement("Class")

            rotate()
            compose.waitUntil(10_000) { exists(hasSetTextAction() and hasText("Class")) }
            compose.onNodeWithText(s(R.string.ok)).performClick()
            Backend.await(what = "名前の変更") {
                Backend.get("families/$familyId/categories/school")?.takeIf { it["name"] == "Class" }
            }
        }
    }

    /** カテゴリの削除のダイアログは回転しても残り、選んだ移し先も変わらない */
    @Test
    fun rotatingKeepsTheDeleteCategoryDialog() {
        with(app) {
            val familyId = signInWithSchoolCategory()
            val defaultName = defaultCategoryName(familyId)
            openSettings()
            categoryDeleteButton(defaultName).performScrollTo().performClick()
            // 移し先の初期値は先頭（School）。それ以外を選んでおく
            val home = hasText("Home") and isSelectable()
            compose.waitUntil(5_000) { exists(home) }
            compose.onNode(home).performClick()
            compose.waitUntil(5_000) { exists(home and isSelected()) }

            rotate()
            compose.waitUntil(10_000) { exists(home and isSelected()) }
            assertTrue("削除するカテゴリ", exists(hasText(s(R.string.category_delete_title, defaultName))))
        }
    }

    /** 履歴は回転しても、読み込んだ続きと見ていた位置が残る */
    @Test
    fun rotatingKeepsTheHistoryPosition() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = Backend.list("families/$familyId/categories").keys.single()
            val me = appUser()
            val count = AppViewModel.HISTORY_PAGE * 2
            for (i in 1..count) Backend.addTodoAs(me, familyId, categoryId, "done$i", "Done #$i.", done = true)
            openMenuItem(R.string.history)
            val index = AppViewModel.HISTORY_PAGE + 5 // 2ページ目
            val seen = hasText("Done #${count - index}.")
            for (i in listOf(AppViewModel.HISTORY_PAGE, index)) {
                compose.waitUntil(15_000) {
                    runCatching { compose.onNode(hasScrollToIndexAction()).performScrollToIndex(i) }.isSuccess &&
                        exists(hasText("Done #${count - i}."))
                }
            }

            rotate()
            compose.waitUntil(10_000) { exists(seen) }
        }
    }

    /** 文字を最大（2倍）にしても、文字が欠けず、シートのボタンに届く */
    @Test
    fun largestFontDoesNotCutTextOrButtons() {
        with(app) {
            prepareTodos()
            setFontScale(2f)
            compose.waitUntil(10_000) { activityConfiguration().fontScale == 2f && exists(row("Buy milk")) }
            val cut = mutableListOf<String>()
            visitScreens { screen -> cutTexts().mapTo(cut) { "$screen: $it" } }
            assertEquals("欠けている文字", emptyList<String>(), cut)
        }
    }

    /** 押せるものとスライダーには、読み上げる名前がある */
    @Test
    fun everyControlHasALabel() {
        with(app) {
            prepareTodos()
            val unnamed = mutableListOf<String>()
            visitScreens { screen -> unnamedControls().mapTo(unnamed) { "$screen: $it" } }
            assertEquals("名前のない部品", emptyList<String>(), unnamed)
        }
    }

    // ----- 画面を順に開く -----

    /** 家族を作り、既定のカテゴリの後ろに School と Home を足して、一覧に出るまで待つ。家族 ID を返す */
    private fun AppDriver.signInWithSchoolCategory(): String {
        val familyId = signInAndCreateFamily()
        val me = appUser()
        Backend.addCategoryAs(me, familyId, "school", "School", order = 1.0)
        Backend.addCategoryAs(me, familyId, "home", "Home", order = 2.0)
        tapRefresh()
        compose.waitUntil(30_000) { exists(tab("School")) && exists(tab("Home")) }
        return familyId
    }

    /** 期限日・割当者・重要の付いた TODO、完了済み、2つ目のカテゴリを用意する */
    private fun AppDriver.prepareTodos() {
        val familyId = signInAndCreateFamily()
        val categoryId = Backend.list("families/$familyId/categories").keys.single()
        val me = appUser()
        Backend.addCategoryAs(me, familyId, "school", "School", order = 1.0)
        Backend.addTodoAs(
            me, familyId, categoryId, "milk", "Buy milk",
            important = true, dueDate = LocalDate.now().minusDays(1).toString(), assigneeUid = me.uid,
        )
        Backend.addTodoAs(me, familyId, categoryId, "car", "Wash car", done = true)
        refresh(untilShown = "Buy milk")
    }

    /** 主な画面、メニュー、シート、ダイアログを順に開き、それぞれで check を呼ぶ */
    private fun AppDriver.visitScreens(check: (screen: String) -> Unit) {
        fun visit(name: String, shown: String) {
            compose.waitUntil(15_000) { exists(hasText(shown)) }
            compose.waitForIdle()
            check(name)
        }
        visit("一覧", "Buy milk")
        compose.onNodeWithContentDescription(s(R.string.sort)).performClick()
        visit("並べ方", s(R.string.sort_title_asc))
        device.pressBack()
        compose.waitUntil(5_000) { !exists(hasText(s(R.string.sort_title_asc))) }

        compose.onNodeWithContentDescription(s(R.string.add)).performClick()
        visit("追加シート", s(R.string.title_hint))
        compose.onNode(hasText(s(R.string.title_hint)) and hasSetTextAction()).performTextInput("Read book")
        reach(s(R.string.add))
        compose.onNode(hasText(s(R.string.add)) and hasClickAction()).performClick()
        compose.waitUntil(5_000) { exists(row("Read book")) && !exists(hasText(s(R.string.title_hint))) }

        compose.onNode(row("Buy milk")).performClick()
        visit("編集シート", s(R.string.note_hint))
        reach(s(R.string.delete))
        compose.onNodeWithText(s(R.string.delete)).performClick()
        visit("削除の確認", s(R.string.delete_confirm))
        compose.onNodeWithText(s(R.string.cancel)).performClick()
        compose.waitUntil(5_000) { !exists(hasText(s(R.string.delete_confirm))) }
        closeSheet()

        openMenuItem(R.string.history)
        visit("履歴", "Wash car")
        compose.onNodeWithContentDescription(s(R.string.back)).performClick()

        openSettings()
        compose.onNodeWithText(s(R.string.advanced)).performScrollTo().performClick()
        visit("設定", s(R.string.invite))
        categoryDeleteButton("School").performScrollTo().performClick()
        visit("カテゴリの削除", s(R.string.category_delete_lead))
        compose.onNodeWithText(s(R.string.cancel)).performClick()
    }

    // ----- 調べ方 -----

    /** 文字の一部が入りきらずに切れているもの。「…」で省略すると決めたもの（題名など）と入力欄は除く */
    private fun AppDriver.cutTexts(): List<String> {
        val texts = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        return compose.onAllNodes(texts, useUnmergedTree = true).fetchSemanticsNodes()
            .filter { SemanticsActions.SetText !in it.config }
            .mapNotNull { node ->
                val layouts = mutableListOf<TextLayoutResult>()
                compose.runOnIdle { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) }
                layouts.firstOrNull { it.isCut() && it.layoutInput.overflow != TextOverflow.Ellipsis }
                    ?.let { "${node.texts().joinToString()}（枠 ${it.size}、文字 ${it.widest()} x ${it.multiParagraph.height}）" }
            }
    }

    /** hasVisualOverflow は1ピクセル未満の端数でも true になるので、はみ出した長さで見る */
    private fun TextLayoutResult.isCut(): Boolean =
        multiParagraph.didExceedMaxLines || multiParagraph.height > size.height + 1 || widest() > size.width + 1

    /** いちばん長い行の幅。中央寄せの行は割り当てられた幅になるので、1行だけなら字そのものの幅を使う */
    private fun TextLayoutResult.widest(): Float =
        if (lineCount == 1) multiParagraph.maxIntrinsicWidth else (0 until lineCount).maxOf { getLineRight(it) - getLineLeft(it) }

    private fun AppDriver.unnamedControls(): List<String> {
        val controls = hasClickAction() or SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)
        return compose.onAllNodes(controls).fetchSemanticsNodes().filter { it.name().isBlank() }
            .map { "${it.config.getOrNull(SemanticsProperties.Role) ?: "部品"} ${it.boundsInRoot}" }
    }

    private fun SemanticsNode.name(): String =
        (config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text })
            .joinToString("")

    /** シートの中のボタンが、必要ならスクロールして、欠けずに画面に入る */
    private fun AppDriver.reach(text: String) {
        val button = compose.onNode(hasText(text) and hasClickAction())
        runCatching { button.performScrollTo() } // スクロールできない場所なら、そのまま見えているかを見る
        compose.waitForIdle()
        val node = button.fetchSemanticsNode()
        // boundsInRoot は、画面やスクロールの枠からはみ出した分が切り取られている
        assertTrue("「$text」が欠けている: ${node.boundsInRoot} / ${node.size}", node.boundsInRoot.height >= node.size.height - 1)
    }

    private fun rotate() {
        app.device.setOrientationLandscape()
        compose.waitUntil(10_000) { activityConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE }
    }

    private fun activityConfiguration(): Configuration {
        lateinit var config: Configuration
        compose.activityRule.scenario.onActivity { config = it.resources.configuration }
        return config
    }
}

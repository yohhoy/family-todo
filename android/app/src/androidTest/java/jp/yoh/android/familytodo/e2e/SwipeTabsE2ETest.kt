package jp.yoh.android.familytodo.e2e

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 一覧の左右のスワイプでのタブの切り替え（設計書4章）の E2E。実行方法は FamilyTodoE2ETest と同じ */
@RunWith(AndroidJUnit4::class)
class SwipeTabsE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app = AppDriver(compose)

    @Before
    fun setUp() {
        assumeTrue("Firebase エミュレータ向けのビルドではない", BuildConfig.USE_FIREBASE_EMULATORS)
        Backend.reset()
    }

    /** 隣のタブへ1つずつ移り、両端では止まる。移った先が追加の初期値になり、カテゴリの並べ替えと削除にも付いていく */
    @Test
    fun swipeMovesToTheNextTabAndStopsAtBothEnds() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val me = appUser()
            val defaultId = defaultCategoryId(familyId)
            val defaultName = defaultCategoryName(familyId)
            Backend.addCategoryAs(me, familyId, "school", "School", order = 0.5)
            Backend.addTodoAs(me, familyId, defaultId, "milk", "Milk")
            Backend.addTodoAs(me, familyId, "school", "note", "Notebook")
            refresh(untilShown = "Milk")
            compose.waitUntil(5_000) { exists(tab("School")) }

            // 左端。TODO が1件もないタブでもスワイプできる
            openTab(s(R.string.target_mine))
            swipeList(PREVIOUS)
            assertSelected(s(R.string.target_mine))
            swipeList(NEXT)
            assertSelected(s(R.string.target_important))
            swipeList(NEXT)
            assertSelected(defaultName)
            assertTrue(shown("Milk"))

            // 少しだけゆっくり動かして離すと、元に戻る
            swipeList(NEXT, distance = 0.2f, stepMs = 50)
            assertSelected(defaultName)
            assertTrue(shown("Milk"))

            // 短くはじいただけでも、離したあとに動いた先のタブが選ばれる
            swipeList(NEXT, distance = 0.1f, stepMs = 5)
            assertSelected("School")
            assertTrue(shown("Notebook"))
            swipeList(PREVIOUS, distance = 0.1f, stepMs = 5)
            assertSelected(defaultName)
            assertTrue(shown("Milk"))

            swipeList(NEXT)
            assertSelected("School")
            assertTrue(shown("Notebook"))
            addTodo("Pencil")
            val added = Backend.await(what = "Pencil の保存") {
                Backend.list("families/$familyId/todos").values.firstOrNull { it["title"] == "Pencil" }
            }
            assertEquals("school", added["categoryId"])

            // スワイプで選んだタブも、家族がカテゴリを並べ替えても変わらない
            Backend.updateCategoryAs(me, familyId, "school", "School", order = -1.0)
            tapRefresh()
            compose.waitUntil(30_000) { left("School") < left(defaultName) }
            assertSelected("School")
            assertTrue(shown("Notebook"))
            swipeList(NEXT)
            assertSelected(defaultName)
            swipeList(PREVIOUS)
            assertSelected("School")

            // 右端
            val last = Backend.list("families/$familyId/categories").values.maxBy { (it["order"] as Number).toDouble() }["name"] as String
            openTab(last)
            swipeList(NEXT)
            assertSelected(last)

            // スワイプで開いていたカテゴリが削除されたら「自分の担当」に戻る
            openTab(s(R.string.target_important))
            swipeList(NEXT)
            assertSelected("School")
            Backend.markCategoryDeleting(familyId, "school")
            tapRefresh()
            compose.waitUntil(30_000) { !exists(tab("School")) }
            assertSelected(s(R.string.target_mine))
            compose.waitForIdle()
            assertEquals("カテゴリの TODO は出ていない", emptyList<String>(), listOf("Notebook", "Pencil", "Milk").filter(::shown))
        }
    }

    /** 縦のスクロール位置はタブごとに覚える。行を持ち上げているあいだは、別の指でもタブを切り替えない */
    @Test
    fun scrollPositionIsKeptAndLiftedRowBlocksSwipe() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val me = appUser()
            val defaultId = defaultCategoryId(familyId)
            val defaultName = defaultCategoryName(familyId)
            val titles = (1..30).map { "Todo%02d".format(it) }
            titles.forEachIndexed { i, title -> Backend.addTodoAs(me, familyId, defaultId, "t$i", title, order = i.toDouble()) }
            refresh(untilShown = titles.first())
            compose.waitForIdle()

            // 縦に動かしてもタブは変わらない
            compose.onRoot().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.4f) }
            assertSelected(defaultName)
            val middle = middleRow(titles)
            assertNotEquals("スクロールしている", titles.first(), middle)
            val top = top(middle)

            swipeList(NEXT)
            assertTrue(!exists(tab(defaultName) and isSelected()))
            swipeList(PREVIOUS)
            assertSelected(defaultName)
            assertEquals("戻ったときに同じ位置を出す", top, top(middle), 1f)

            val lifted = compose.onNode(row(middle)).fetchSemanticsNode().boundsInRoot.center
            compose.onRoot().performTouchInput {
                down(0, lifted)
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200)
                // 持ち上げた指を横に動かしても、別の指で横になぞっても、タブは変わらない
                repeat(STEPS) { moveBy(0, Offset(-width * 0.3f / STEPS, 0f), delayMillis = 16) }
                down(1, Offset(width * 0.85f, height * 0.75f))
                repeat(STEPS) { moveBy(1, Offset(-width * 0.7f / STEPS, 0f), delayMillis = 16) }
                up(1)
                up(0)
            }
            assertSelected(defaultName)
            assertTrue(shown(middle))
            assertTrue("編集シートは開かない", !exists(hasText(s(R.string.delete))))

            // 離せば、またスワイプできる
            swipeList(NEXT)
            assertTrue(!exists(tab(defaultName) and isSelected()))
        }
    }

    private fun assertSelected(name: String) {
        compose.waitForIdle()
        assertTrue("「$name」が選ばれている", app.exists(app.tab(name) and isSelected()))
        assertLineCentered(name)
    }

    /** 下線が、選んだタブの中央にある。タブの下端から2dp上の色で見る（端の色と違うところが下線） */
    private fun assertLineCentered(name: String) {
        val pixels = compose.onNode(app.tab(name)).captureToImage().toPixelMap()
        val y = pixels.height - with(compose.density) { 2.dp.roundToPx() }
        val line = (0 until pixels.width).filter { pixels[it, y] != pixels[0, y] }
        assertTrue("「$name」に下線がある", line.isNotEmpty())
        assertEquals("「$name」の下線の中央", pixels.width / 2f, (line.first() + line.last()) / 2f, 3f)
    }

    /** 行が画面の中に出ているか（隣のページは、画面の外に用意されていることがある） */
    private fun shown(title: String): Boolean =
        compose.onAllNodes(app.row(title)).fetchSemanticsNodes().any { it.boundsInRoot.width > 0f && it.boundsInRoot.height > 0f }

    private fun left(name: String): Float = compose.onNode(app.tab(name)).fetchSemanticsNode().positionInRoot.x

    /** 画面の中ほどに出ている行 */
    private fun middleRow(titles: List<String>): String {
        val center = compose.onRoot().fetchSemanticsNode().boundsInRoot.center.y
        return titles.filter(::shown).minBy { kotlin.math.abs(app.top(it) - center) }
    }

    /** 一覧の中ほどを横になぞる。direction は [NEXT] か [PREVIOUS]、distance は画面の幅に対する割合 */
    private fun swipeList(direction: Int, distance: Float = 0.6f, stepMs: Long = 16) {
        compose.onRoot().performTouchInput {
            down(Offset(width * (0.5f + direction * 0.3f), height * 0.6f))
            repeat(STEPS) { moveBy(Offset(-direction * width * distance / STEPS, 0f), delayMillis = stepMs) }
            if (stepMs > 16) advanceEventTime(200) // 速さで隣へ送られないよう、止めてから離す
            up()
        }
        compose.waitForIdle()
    }

    private companion object {
        const val NEXT = 1
        const val PREVIOUS = -1
        const val STEPS = 12
    }
}

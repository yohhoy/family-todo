package jp.yoh.android.familytodo.e2e

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicReference
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.data.SortMode
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.isOnline
import jp.yoh.android.familytodo.sync.WidgetRedrawWorker
import jp.yoh.android.familytodo.ui.AppViewModel
import jp.yoh.android.familytodo.ui.DONE_ALPHA
import jp.yoh.android.familytodo.ui.formatDue
import jp.yoh.android.familytodo.ui.isRed
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ウィジェットの操作の E2E（設計書5章）。OS を通して描かれた本物のウィジェットを、
 * テストの中の置き場（WidgetPlace）に出して押す。ランチャーでの配置と見え方は手動チェックリスト。
 * 実行方法は FamilyTodoE2ETest と同じ
 */
@RunWith(AndroidJUnit4::class)
class WidgetE2ETest {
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
        app.goOnline()
        app.setFontScale(1f)
        widgets.removeAll()
    }

    /** チェックと星、行のタップ、更新ボタン。編集シートは閉じずにホームへ戻っても保存する（設計書3章・5章） */
    @Test
    fun buttonsAndRowsWork() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = defaultCategoryId(familyId)
            val papa = addFamilyMember("パパ")
            place(ViewTarget.OfCategory(categoryId))

            Backend.addTodoAs(papa, familyId, categoryId, "milk", "Buy milk", assigneeUid = papa.uid)
            tapRefreshUntil(By.text("Buy milk"))
            assertIconAlpha(255, R.string.mark_done, R.string.important_off)
            assertEquals("担当の丸", 255, badgeAlpha("パ"))

            tap(By.desc(s(R.string.important_off)))
            find(By.desc(s(R.string.important_on)))
            Backend.await(what = "重要の保存") { todo(familyId, "milk").takeIf { it["important"] == true } }

            tap(By.desc(s(R.string.mark_done)))
            find(By.desc(s(R.string.mark_undone)))
            Backend.await(what = "完了の保存") { todo(familyId, "milk").takeIf { it["done"] == true } }
            // 完了済の行は全体を薄くする（設計書7章）。題名の色は、アプリが描き直さなくてもダークモードに追従する
            val faded = (255 * DONE_ALPHA).toInt()
            assertIconAlpha(faded, R.string.mark_undone, R.string.important_on)
            assertEquals("担当の丸", faded, badgeAlpha("パ"))
            for (night in listOf(true, false)) {
                widgets.recreateView(night)
                find(By.text("Buy milk"))
                val color = widgetText("Buy milk").currentTextColor
                assertEquals("完了済の題名 night=$night", 255 * DONE_ALPHA, Color.alpha(color).toFloat(), 1f)
                assertEquals("完了済の題名は明るい色 night=$night", night, Color.luminance(color) > 0.4f)
            }

            tap(By.text("Buy milk"))
            awaitCompose(hasText(s(R.string.note_hint)) and hasSetTextAction())
            compose.onNode(hasText(s(R.string.note_hint)) and hasSetTextAction()).performTextInput("2 bottles")
            device.pressHome()
            Backend.await(what = "メモの保存") { todo(familyId, "milk").takeIf { it["note"] == "2 bottles" } }
        }
    }

    /** ＋の初期値は表示対象に合わせる。表示対象は見出しのタップで変えられる（設計書5章・6章） */
    @Test
    fun addStartsFromTheTargetChosenInTheHeader() {
        with(app) {
            val familyId = signInAndCreateFamily()
            addSchoolCategory(familyId)
            place(ViewTarget.OfCategory("school"))

            find(By.text("School"))
            tap(By.desc(s(R.string.add)))
            awaitCompose(hasText(s(R.string.title_hint)) and hasSetTextAction())
            submitAddSheet("Notebook")
            val notebook = Backend.await(what = "Notebook の保存") { todoByTitle(familyId, "Notebook") }
            assertEquals("school", notebook["categoryId"])
            assertEquals(null, notebook["assigneeUid"])
            find(By.text("Notebook"))

            tap(By.text("School"))
            awaitCompose(hasText(s(R.string.widget_choose_target)))
            compose.onNodeWithText(s(R.string.target_mine)).performClick()
            find(By.text(s(R.string.target_mine)))
            assertTrue("担当していない TODO は消える", device.wait(Until.gone(By.text("Notebook")), WAIT_MS))
            tap(By.desc(s(R.string.add)))
            awaitCompose(hasText(s(R.string.title_hint)) and hasSetTextAction())
            submitAddSheet("Call grandma")
            assertEquals(uid(), Backend.await(what = "Call grandma の保存") { todoByTitle(familyId, "Call grandma") }["assigneeUid"])

            tap(By.text(s(R.string.target_mine)))
            awaitCompose(hasText(s(R.string.widget_choose_target)))
            compose.onNodeWithText(s(R.string.target_important)).performClick()
            find(By.text(s(R.string.target_important)))
            tap(By.desc(s(R.string.add)))
            awaitCompose(hasText(s(R.string.title_hint)) and hasSetTextAction())
            submitAddSheet("Pay rent")
            assertEquals(true, Backend.await(what = "Pay rent の保存") { todoByTitle(familyId, "Pay rent") }["important"])
            find(By.text("Pay rent"))
        }
    }

    /** 見出しのボタンで、ウィジェットと同じ対象のタブを開く。設定を開いたままでも一覧に戻る（設計書5章） */
    @Test
    fun openAppButtonShowsTheSameTarget() {
        with(app) {
            val familyId = signInAndCreateFamily()
            addSchoolCategory(familyId)
            val schoolTab = tab("School") and isSelected()
            val id = place(ViewTarget.OfCategory("school"))
            tap(By.desc(s(R.string.widget_open_app)))
            // ウィジェットの置き場もアプリの画面なので、作り直して元の画面に戻す。重ねて開いていれば、ここで戻らない
            Backend.await(what = "アプリを開く") {
                var opened = false
                compose.activityRule.scenario.onActivity {
                    opened = ViewModelProvider(it)[AppViewModel::class.java].openedFromWidget == id
                }
                true.takeIf { opened }
            }
            compose.activityRule.scenario.recreate()
            awaitCompose(schoolTab)

            // 切り替えるのは開いたときだけ。そのあと選んだタブは、画面を作り直しても保つ
            openTab(s(R.string.target_mine))
            compose.activityRule.scenario.recreate()
            awaitCompose(tab(s(R.string.target_mine)) and isSelected())

            openSettings()
            compose.activityRule.scenario.onActivity {
                it.startActivity(Intent(it, MainActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
            }
            awaitCompose(schoolTab)
        }
    }

    /**
     * 機内モードで更新すると「オフライン」が短く出て、また押せるようになる（設計書5章）。
     * 出ている間に押しても「更新中」のまま固まらず、もう一度取得する
     */
    @Test
    fun refreshingOfflineShowsANoteAndRecovers() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = defaultCategoryId(familyId)
            place(ViewTarget.OfCategory(categoryId))
            find(By.text(s(R.string.widget_empty)))

            goOffline()
            tap(By.desc(s(R.string.refresh)))
            find(By.text(s(R.string.widget_offline)))
            tap(By.desc(s(R.string.refresh)))
            find(By.text(s(R.string.widget_refreshing)))
            find(By.text(s(R.string.widget_offline)))
            assertTrue("「オフライン」が消えない", device.wait(Until.gone(By.text(s(R.string.widget_offline))), WAIT_MS))

            goOnline()
            Backend.await(what = "オンラインに戻る") { true.takeIf { context.isOnline() } }
            Backend.addTodoAs(appUser(), familyId, categoryId, "milk", "Buy milk")
            tapRefreshUntil(By.text("Buy milk"))
        }
    }

    /** 家族の変更の通知を受けたときと、並べ方を変えたときは、何も押さなくてもウィジェットを描き直す（設計書5章・8章・11章） */
    @Test
    fun notificationUpdatesTheWidget() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = defaultCategoryId(familyId)
            val papa = addFamilyMember("パパ")
            place(ViewTarget.OfCategory(categoryId))
            find(By.text(s(R.string.widget_empty)))

            Backend.addTodoAs(papa, familyId, categoryId, "milk", "Buy milk", order = 0.0)
            Backend.addTodoAs(papa, familyId, categoryId, "apple", "Apple", order = 1.0)
            receiveNotification(sender = "papa-device")
            assertTrue("通知を受けても出ない", device.wait(Until.hasObject(By.text("Buy milk")), 40_000) == true)

            // 並べ方を変えたときも、すぐ描き直す（設計書5章）。メニューと同じ処理を呼ぶ。対象ごとの並びは OrderingTest
            fun awaitFirst(first: String, second: String) = Backend.await(what = "$first が $second より上") {
                // 描き直しの途中は、行の位置を読めないことがある
                runCatching { find(By.text(first)).visibleBounds.top < find(By.text(second)).visibleBounds.top }.getOrNull().takeIf { it == true }
            }
            awaitFirst("Buy milk", "Apple")
            widgets.awaitDrawingFinished() // 残っていると、並べ方の変化を自分で見つけて描き直してしまう
            runBlocking { context.graph.repo.setSortMode(ViewTarget.OfCategory(categoryId), SortMode.TITLE_ASC) }
            awaitFirst("Apple", "Buy milk")
        }
    }

    /**
     * オフラインのまま日付が変わっても、描き直しの作業だけで、期限の色と前日の完了が切り替わる（設計書8章）。
     * 日付が変わるのを待つ代わりに、アプリの時間帯を22時から翌1時にずらす。1時間おきの登録は PeriodicWorkTest
     */
    @Test
    fun redrawAfterMidnightUpdatesTheWidgetOffline() {
        val zone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(zoneWhereTimeIs(hour = 22))
            with(app) {
                val familyId = signInAndCreateFamily()
                val categoryId = defaultCategoryId(familyId)
                val due = LocalDate.now()
                place(ViewTarget.OfCategory(categoryId))
                goOffline()
                val twoHoursAgo = System.currentTimeMillis() - 2 * 3600_000
                runBlocking {
                    context.graph.store.update { st ->
                        val late = TodoItem("late", categoryId, "Pay rent", dueDate = due.toString())
                        val done = TodoItem("done", categoryId, "Wash car", done = true, doneAt = twoHoursAgo)
                        st.copy(todos = mapOf(late.id to late, done.id to done))
                    }
                }
                find(By.text("Wash car"))
                assertFalse(isRed(widgetText(formatDue(due.toString(), due, relative = true)).currentTextColor))

                widgets.awaitDrawingFinished() // 夜中と同じように、描画の処理が残っていない状態から始める
                TimeZone.setDefault(zoneWhereTimeIs(hour = 25))
                val today = LocalDate.now()
                assertEquals(due.plusDays(1), today)
                WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<WidgetRedrawWorker>().build())

                assertTrue("前日の完了が残っている", device.wait(Until.gone(By.text("Wash car")), WAIT_MS))
                find(By.text("Pay rent"))
                assertTrue("期限切れが赤くない", isRed(widgetText(formatDue(due.toString(), today, relative = true)).currentTextColor))
            }
        } finally {
            TimeZone.setDefault(zone)
        }
    }

    /** いまが hour 時になる時間帯（25 なら翌日の1時） */
    private fun zoneWhereTimeIs(hour: Int): TimeZone {
        val now = Instant.now().atOffset(ZoneOffset.UTC)
        var minutes = 22 * 60 - (now.hour * 60 + now.minute)
        if (minutes <= -12 * 60) minutes += 24 * 60
        if (minutes > 12 * 60) minutes -= 24 * 60
        return TimeZone.getTimeZone(ZoneOffset.ofTotalSeconds((minutes + (hour - 22) * 60) * 60))
    }

    /** 最小の大きさでも見出しが欠けず、残りはスクロールで見える。広げると全件が出る（設計書5章） */
    @Test
    fun fitsFromTheSmallestSizeToAllRows() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = defaultCategoryId(familyId)
            val titles = (1..10).map { "Task #$it." }
            titles.forEachIndexed { i, t -> Backend.addTodoAs(appUser(), familyId, categoryId, "t$i", t, order = i.toDouble()) }
            val density = context.resources.displayMetrics.density
            place(ViewTarget.OfCategory(categoryId), widthDp = widgets.minSize.width, heightDp = widgets.minSize.height)
            tapRefreshUntil(By.text(titles.first()))

            for (header in listOf(By.text(defaultCategoryName(familyId)), By.desc(s(R.string.widget_open_app)), By.desc(s(R.string.refresh)), By.desc(s(R.string.add)))) {
                val visible = find(header).visibleBounds
                assertTrue("見出しが欠けている: $visible", visible.height() >= 16 * density && visible.width() >= 16 * density)
            }
            assertFalse("最小では全件は入らない", device.hasObject(By.text(titles.last())))
            find(By.scrollable(true)).scrollUntil(Direction.DOWN, Until.hasObject(By.text(titles.last())))
            find(By.text(titles.last()))

            resize(widthDp = 320f, heightDp = 600f)
            for (t in titles) find(By.text(t))
        }
    }

    /**
     * 件数の多いカテゴリに切り替えても更新され、残りの件数のタップでアプリが開く（設計書5章・15章）。
     * 全行を送っていたときは、OS の転送の上限を超えて、切り替える前の表示のまま残った。
     * 行に出すものをすべて付け、題名も最長にして、2つのウィジェットを同時に描き直す
     */
    @Test
    fun switchesToACategoryWithManyTodos() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = defaultCategoryId(familyId)
            val count = Limits.WIDGET_ROWS + 10
            for (i in 1..count) {
                Backend.addTodoAs(
                    appUser(), familyId, categoryId, "t$i", "$i ".padEnd(Limits.TITLE, 'あ'), important = true,
                    dueDate = "2025-01-05", assigneeUid = uid(), order = i.toDouble(), note = "メモ",
                )
            }
            addSchoolCategory(familyId)
            Backend.await(what = "取得") { true.takeIf { runBlocking { context.graph.store.current() }.todos.size == count } }
            runBlocking { context.graph.repo.setWidgetTransparency(Limits.MAX_WIDGET_TRANSPARENCY) }
            val school = ViewTarget.OfCategory("school")
            val ids = listOf(place(school), widgets.addHidden(school))
            find(By.text("School"))

            // 送るのに失敗すると、そのあとの更新も届かなくなるので、行き来して確かめる
            for (target in listOf(ViewTarget.OfCategory(categoryId), school, ViewTarget.OfCategory(categoryId))) {
                for (id in ids) runBlocking { context.graph.repo.setWidgetTarget(id, target) }
                find(By.text(if (target == school) "School" else defaultCategoryName(familyId)))
            }
            // 行のほかに、残りの件数の行が付く
            Backend.await(what = "一覧の行") { true.takeIf { listCount() == Limits.WIDGET_ROWS + 1 } }

            val more = By.text(context.getString(R.string.widget_more, count - Limits.WIDGET_ROWS))
            compose.activityRule.scenario.onActivity { listView()!!.setSelection(Limits.WIDGET_ROWS) }
            tap(more)
            Backend.await(what = "アプリを開く") {
                var opened = false
                compose.activityRule.scenario.onActivity {
                    opened = ViewModelProvider(it)[AppViewModel::class.java].openedFromWidget == ids.first()
                }
                true.takeIf { opened }
            }
        }
    }

    /** 最小の幅でも、期限日と割当者の付いた行の題名（5文字）が省略されずに読める（設計書5章） */
    @Test
    fun titleIsReadableAtTheSmallestWidth() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = defaultCategoryId(familyId)
            val due = LocalDate.now().toString()
            Backend.addTodoAs(appUser(), familyId, categoryId, "milk", "牛乳を買う", dueDate = due, assigneeUid = uid())
            refresh(untilShown = "牛乳を買う")
            place(ViewTarget.OfCategory(categoryId), widthDp = widgets.minSize.width)
            find(By.desc(s(R.string.important_off)))
            assertEquals("欠けているもの", emptyList<String>(), cutViews(titles = emptySet()))
        }
    }

    /** 文字を最大（2倍）にしても、ウィジェットの文字が欠けず、題名と星が見える */
    @Test
    fun largestFontDoesNotCutTheWidget() {
        with(app) {
            val familyId = signInAndCreateFamily()
            val categoryId = defaultCategoryId(familyId)
            val today = LocalDate.now()
            Backend.addTodoAs(appUser(), familyId, categoryId, "milk", "牛乳を買う", dueDate = today.toString(), assigneeUid = uid())
            refresh(untilShown = "牛乳を買う")
            setFontScale(2f)
            var scale = 1f
            compose.waitUntil(10_000) {
                compose.activityRule.scenario.onActivity { scale = it.resources.configuration.fontScale }
                scale == 2f
            }
            place(ViewTarget.OfCategory(categoryId))
            find(By.desc(s(R.string.important_off)))
            assertEquals("欠けているもの", emptyList<String>(), cutViews(titles = setOf("牛乳を買う", defaultCategoryName(familyId))))
        }
    }

    /** ウィジェットの中で欠けている文字と画像。題名と見出し（titles）は「…」で省略してよいが、2文字分の幅は要る */
    private fun cutViews(titles: Set<String>): List<String> {
        val found = mutableListOf<String>()
        compose.activityRule.scenario.onActivity {
            for (v in allViews(widget)) {
                if (!v.isShown) continue
                val visible = Rect()
                val shown = v.getLocalVisibleRect(visible)
                val whole = shown && visible.width() >= v.width - 1 && visible.height() >= v.height - 1
                if (v is TextView && v.text.isNotEmpty()) {
                    val needed = v.paint.measureText(v.text.toString())
                    val width = v.width - v.totalPaddingLeft - v.totalPaddingRight
                    val height = v.height - v.totalPaddingTop - v.totalPaddingBottom
                    val lineHeight = v.layout?.getLineBottom(0) ?: 0
                    val cut = if (v.text.toString() in titles) width < minOf(needed, v.textSize * 2) else needed > width + 1
                    if (!whole || cut || lineHeight > height + 1) {
                        found += "「${v.text}」（枠 $width x $height、文字 $needed x $lineHeight、見えている範囲 $visible）"
                    }
                } else if (v is ImageView && v.contentDescription != null && !whole) {
                    found += "${v.contentDescription}（${v.width} x ${v.height}、見えている範囲 $visible）"
                }
            }
        }
        return found
    }

    /** 置くときに表示対象を選ぶ。選ばずに閉じたら置かない（設計書5章） */
    @Test
    fun choosesTheTargetWhenPlaced() {
        with(app) {
            signInAndCreateFamily()
            val cancelled = configureWidget(42) { compose.onNodeWithText(s(R.string.cancel)).performClick() }
            assertEquals(Activity.RESULT_CANCELED, cancelled.resultCode)
            val chosen = configureWidget(42) {
                compose.onNode(hasText(s(R.string.target_mine)) and hasAnyAncestor(isDialog())).performClick()
            }
            assertEquals(Activity.RESULT_OK, chosen.resultCode)
            assertEquals(42, chosen.data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
            assertEquals(ViewTarget.Mine, runBlocking { context.graph.store.current().settings.widgetTargets[42] })
        }
    }

    /**
     * ホームアプリの代わりに設定の画面を開き、choose で選んだ結果を返す。
     * MainActivity の上に ActivityScenario を重ねると、終わるときに45秒止まるので、MainActivity から開く
     */
    private fun configureWidget(appWidgetId: Int, choose: () -> Unit): ActivityResult {
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
            .setClassName(app.context, "jp.yoh.android.familytodo.widget.WidgetTargetActivity")
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        val result = AtomicReference<ActivityResult>()
        lateinit var launcher: ActivityResultLauncher<Intent>
        compose.activityRule.scenario.onActivity {
            launcher = it.activityResultRegistry.register("configure", ActivityResultContracts.StartActivityForResult(), result::set)
            launcher.launch(intent)
        }
        awaitCompose(hasText(app.s(R.string.widget_choose_target)))
        choose()
        compose.waitUntil(WAIT_MS) { result.get() != null }
        compose.activityRule.scenario.onActivity { launcher.unregister() }
        return result.get()
    }

    /** ホーム画面から外すと、そのウィジェットの表示対象の設定も消える。アプリは落ちない */
    @Test
    fun removingTheWidgetForgetsItsTarget() {
        with(app) {
            signInAndCreateFamily()
            val id = place(ViewTarget.Mine)
            widgets.remove(id)
            Backend.await(what = "設定の削除") {
                true.takeIf { runBlocking { id !in context.graph.store.current().settings.widgetTargets } }
            }
        }
    }

    // ----- ウィジェットの置き場 -----

    private val widget get() = widgets.view

    private fun place(target: ViewTarget, widthDp: Float = 320f, heightDp: Float = 400f): Int = widgets.place(target, widthDp, heightDp)

    private fun resize(widthDp: Float, heightDp: Float) = widgets.resize(widthDp, heightDp)

    private fun find(selector: BySelector): UiObject2 = widgets.find(selector)

    /**
     * ウィジェットから開いたシートやダイアログ（Compose）が出るまで待つ。
     * Compose のテスト用の時計は UiAutomator で待つ間は進まないので、find では待てない
     */
    private fun awaitCompose(matcher: SemanticsMatcher) =
        compose.waitUntil(WAIT_MS) { app.exists(matcher) }

    private fun tap(selector: BySelector) = find(selector).click()

    /** 更新ボタンは取得中は押せず、起動時の取得と重なることもあるので、出るまで押し直す */
    private fun tapRefreshUntil(selector: BySelector) {
        repeat(8) {
            tap(By.desc(app.s(R.string.refresh)))
            if (app.device.wait(Until.hasObject(selector), 5_000) == true) return
        }
        throw AssertionError("更新しても出ない: $selector")
    }

    /** ウィジェットの中の、文字が text の TextView */
    private fun assertIconAlpha(expected: Int, @StringRes vararg descriptions: Int) =
        compose.activityRule.scenario.onActivity {
            val icons = allViews(widget).filterIsInstance<ImageView>().toList()
            for (d in descriptions.map { app.s(it) }) assertEquals(d, expected, icons.single { it.contentDescription == d }.imageAlpha)
        }

    /** 割当者の印の、頭文字の後ろの丸の濃さ */
    private fun badgeAlpha(initial: String): Int {
        val badge = widgetText(initial).parent as ViewGroup
        var alpha = -1
        compose.activityRule.scenario.onActivity { alpha = allViews(badge).filterIsInstance<ImageView>().single().imageAlpha }
        return alpha
    }

    private fun widgetText(text: String): TextView {
        var found: TextView? = null
        compose.activityRule.scenario.onActivity { found = allViews(widget).filterIsInstance<TextView>().firstOrNull { it.text.toString() == text } }
        return found ?: throw AssertionError("ウィジェットに「$text」がない")
    }

    private fun listView(): ListView? = allViews(widget).filterIsInstance<ListView>().firstOrNull()

    private fun listCount(): Int? {
        var count: Int? = null
        compose.activityRule.scenario.onActivity { count = listView()?.adapter?.count }
        return count
    }

    private fun allViews(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(allViews(v.getChildAt(i)))
    }

    private fun AppDriver.addSchoolCategory(familyId: String) {
        Backend.addCategoryAs(appUser(), familyId, "school", "School", order = 0.5)
        tapRefresh()
        compose.waitUntil(30_000) { exists(tab("School")) }
    }

    private fun todo(familyId: String, id: String): Map<String, Any?> = Backend.get("families/$familyId/todos/$id")!!

    private fun todoByTitle(familyId: String, title: String): Map<String, Any?>? =
        Backend.list("families/$familyId/todos").values.firstOrNull { it["title"] == title }

    private companion object {
        const val WAIT_MS = WidgetPlace.WAIT_MS
    }
}

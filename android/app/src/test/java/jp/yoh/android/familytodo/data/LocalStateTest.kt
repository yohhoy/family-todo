package jp.yoh.android.familytodo.data

import jp.yoh.android.familytodo.ui.AppColors
import jp.yoh.android.familytodo.ui.AssigneeMark
import jp.yoh.android.familytodo.ui.assigneeMarkOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 端末内の状態から決まる、画面の初期値・選択肢・メンバーの表示 */
class LocalStateTest {
    private val state = LocalState(
        uid = "me",
        memberUids = listOf("me", "papa"),
        memberNames = mapOf("me" to "ママ", "papa" to "😀パパ", "former" to "もと"),
        categories = listOf(
            Category("home", "家", 1.0),
            Category("shop", "買い物", 0.0),
            Category("gone", "削除中", -1.0, deleting = true),
        ).associateBy { it.id },
    )

    private fun lastUsed(id: String?) = state.copy(settings = DeviceSettings(lastCategoryId = id))

    // ----- 追加シートの初期値（設計書6章） -----

    @Test
    fun newTodoTakesTheCategoryOfTheOpenTab() {
        val tab = ViewTarget.OfCategory("home")
        assertEquals("home", lastUsed("shop").categoryIdForNew(tab.initialCategoryId))
    }

    @Test
    fun newTodoFromMineOrImportantTakesTheLastUsedCategory() {
        for (target in listOf(ViewTarget.Mine, ViewTarget.Important)) {
            assertEquals("home", lastUsed("home").categoryIdForNew(target.initialCategoryId))
        }
    }

    @Test
    fun newTodoNeverDefaultsToACategoryThatCannotBeChosen() {
        // 削除中か、もう無いカテゴリは飛ばす。どれも使えなければ並び順の先頭
        assertEquals("home", lastUsed("home").categoryIdForNew("gone"))
        assertEquals("shop", lastUsed("gone").categoryIdForNew(null))
        assertEquals("shop", lastUsed("missing").categoryIdForNew("missing"))
        assertEquals("shop", lastUsed(null).categoryIdForNew(null))
        assertNull(LocalState().categoryIdForNew("home"))
    }

    @Test
    fun onlyTheMineTabAssignsTheNewTodoToMe() {
        assertEquals("me", ViewTarget.Mine.initialAssigneeUid("me"))
        assertNull(ViewTarget.Important.initialAssigneeUid("me"))
        assertNull(ViewTarget.OfCategory("home").initialAssigneeUid("me"))
    }

    @Test
    fun onlyTheImportantTabStarsTheNewTodo() {
        assertEquals(true, ViewTarget.Important.initialImportant)
        assertEquals(false, ViewTarget.Mine.initialImportant)
        assertEquals(false, ViewTarget.OfCategory("home").initialImportant)
    }

    @Test
    fun categoriesBeingDeletedAreNotOffered() {
        // 設定画面には「削除を再開」のために残し、選択肢と表示対象からは除く（設計書12章・15章）
        assertEquals(listOf("gone", "shop", "home"), state.sortedCategories.map { it.id })
        assertEquals(listOf("shop", "home"), state.selectableCategories.map { it.id })
        assertEquals(
            listOf(ViewTarget.Mine, ViewTarget.Important, ViewTarget.OfCategory("shop"), ViewTarget.OfCategory("home")),
            state.viewTargets,
        )
    }

    @Test
    fun appOpensAtTheTargetOfTheWidget() {
        val targets = mapOf(
            1 to ViewTarget.Mine,
            2 to ViewTarget.Important,
            3 to ViewTarget.OfCategory("home"),
            4 to ViewTarget.OfCategory("gone"),
            5 to ViewTarget.OfCategory("missing"),
        )
        val s = state.copy(settings = DeviceSettings(widgetTargets = targets))
        fun tab(appWidgetId: Int) = s.shownTarget(s.settings.widgetTarget(appWidgetId))
        for (id in 1..3) assertEquals(targets[id], tab(id))
        // 削除中か、もう無いカテゴリと、知らないウィジェットは「自分の担当」（設計書5章）
        for (id in listOf(4, 5, 99)) assertEquals(ViewTarget.Mine, tab(id))
    }

    // ----- ウィジェットの背景の透過度（設計書5章） -----

    @Test
    fun widgetTransparencySnapsToTheChoices() {
        for (percent in 0..80 step 10) assertEquals(percent, normalizeWidgetTransparency(percent))
        assertEquals(40, normalizeWidgetTransparency(44))
        assertEquals(50, normalizeWidgetTransparency(45))
        assertEquals(0, normalizeWidgetTransparency(-10))
        assertEquals(80, normalizeWidgetTransparency(100))
        assertEquals(80, normalizeWidgetTransparency(Int.MAX_VALUE))
    }

    @Test
    fun widgetIsOpaqueUntilTransparencyIsChosen() {
        fun alpha(percent: Int) = DeviceSettings(widgetTransparency = percent).widgetBackgroundAlpha
        assertEquals(1f, DeviceSettings().widgetBackgroundAlpha, 0f)
        assertEquals(0.7f, alpha(30), 0.001f)
        // 保存された値が範囲を外れていても、背景を消さない
        assertEquals(0.2f, alpha(100), 0.001f)
    }

    /** 文字の後ろは、背景の透過度を上げても、下地と合わせて 30% までしか透けない（設計書5章） */
    @Test
    fun widgetPlateKeepsTextReadable() {
        for (percent in 0..80 step 10) {
            val settings = DeviceSettings(widgetTransparency = percent)
            if (percent <= 30) assertEquals("$percent%: 下地なし", 0f, settings.widgetPlateAlpha, 0f)
            val through = (1 - settings.widgetBackgroundAlpha) * (1 - settings.widgetPlateAlpha)
            assertEquals("$percent%", minOf(percent, 30) / 100f, through, 0.001f)
        }
    }

    // ----- 退出したメンバー（設計書2章・13章） -----

    @Test
    fun formerMembersAreShownAsLeft() {
        assertEquals("ママ", state.memberName("me"))
        assertNull(state.memberName(null))
        // 名前が残っていても、memberUids にいなければ退出した人として扱う
        for (uid in listOf("former", "unknown")) {
            assertEquals(LocalState.LEFT_MEMBER, state.memberName(uid))
            assertEquals("色分けしない「?」", AssigneeMark("?", null), assigneeMarkOf(state, uid))
        }
    }

    @Test
    fun badgeShowsTheFirstCharacterOfTheNickname() {
        assertEquals("マ", assigneeMarkOf(state, "me")?.initial)
        assertEquals("😀", assigneeMarkOf(state, "papa")?.initial) // 絵文字を途中で切らない
        assertNull(assigneeMarkOf(state, null))
    }

    @Test
    fun badgeColorFollowsTheOrderOfJoining() {
        val colors = AppColors.Members
        val uids = List(colors.size + 1) { "u$it" }
        val family = state.copy(memberUids = uids)
        assertEquals(colors, uids.take(colors.size).map { assigneeMarkOf(family, it)?.color })
        assertEquals("足りなければ最初の色に戻る", colors.first(), assigneeMarkOf(family, uids.last())?.color)
    }

    // ----- 並べ方（設計書7章） -----

    @Test
    fun sortModeIsKeptPerTarget() {
        val c1 = ViewTarget.OfCategory("c1")
        val s = LocalState(categories = mapOf("c1" to Category("c1", "買物"), "c2" to Category("c2", "家事")))
            .withSortMode(c1, SortMode.TITLE_DESC)
        assertEquals(SortMode.TITLE_DESC, s.settings.sortMode(c1))
        for (other in listOf(ViewTarget.Mine, ViewTarget.Important, ViewTarget.OfCategory("c2"))) {
            assertEquals(SortMode.MANUAL, s.settings.sortMode(other))
        }
        // 「手動順にする」の案内を出しているあいだに、そのカテゴリが消えたとき
        assertEquals(s, s.withSortMode(ViewTarget.OfCategory("gone"), SortMode.MANUAL))
    }
}

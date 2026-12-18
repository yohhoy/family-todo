package jp.yoh.android.familytodo.data

import jp.yoh.android.familytodo.ui.initialOf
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
    fun newTodoFromAllOrMineTakesTheLastUsedCategory() {
        for (target in listOf(ViewTarget.All, ViewTarget.Mine)) {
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
        assertNull(ViewTarget.All.initialAssigneeUid("me"))
        assertNull(ViewTarget.OfCategory("home").initialAssigneeUid("me"))
    }

    @Test
    fun categoriesBeingDeletedAreNotOffered() {
        // 設定画面には「削除を再開」のために残し、選択肢と表示対象からは除く（設計書12章・15章）
        assertEquals(listOf("gone", "shop", "home"), state.sortedCategories.map { it.id })
        assertEquals(listOf("shop", "home"), state.selectableCategories.map { it.id })
        assertEquals(
            listOf(ViewTarget.All, ViewTarget.Mine, ViewTarget.OfCategory("shop"), ViewTarget.OfCategory("home")),
            state.viewTargets,
        )
    }

    // ----- 退出したメンバー（設計書2章・13章） -----

    @Test
    fun formerMembersAreShownAsLeft() {
        assertEquals("ママ", state.memberName("me"))
        assertNull(state.memberName(null))
        // 名前が残っていても、memberUids にいなければ退出した人として扱う
        for (uid in listOf("former", "unknown")) {
            assertEquals(LocalState.LEFT_MEMBER, state.memberName(uid))
            assertEquals("?", initialOf(state, uid))
        }
    }

    @Test
    fun badgeShowsTheFirstCharacterOfTheNickname() {
        assertEquals("マ", initialOf(state, "me"))
        assertEquals("😀", initialOf(state, "papa")) // 絵文字を途中で切らない
        assertNull(initialOf(state, null))
    }
}

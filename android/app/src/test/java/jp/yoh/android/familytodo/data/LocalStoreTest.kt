package jp.yoh.android.familytodo.data

import androidx.datastore.core.CorruptionException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** 端末内データの保存形式。読めなくなると未送信の操作や設定が失われるので、往復と互換性を確かめる */
class LocalStoreTest {
    private fun write(s: LocalState): String =
        ByteArrayOutputStream().also { runBlocking { LocalStateSerializer.writeTo(s, it) } }.toString(Charsets.UTF_8)

    private fun read(text: String): LocalState =
        runBlocking { LocalStateSerializer.readFrom(ByteArrayInputStream(text.toByteArray())) }

    @Test
    fun roundTripsEverything() {
        val state = LocalState(
            uid = "u1",
            familyId = "f1",
            topicFamilyId = "f1",
            memberUids = listOf("u1", "u2"),
            memberNames = mapOf("u1" to "ママ", "u2" to "パパ"),
            changedAt = 100,
            cursor = 90,
            lastSyncAt = 120,
            todos = mapOf(
                "t1" to TodoItem(
                    id = "t1", categoryId = "c1", title = "🛒 牛乳", note = "2本", done = true,
                    doneAt = 110, assigneeUid = "u2", dueDate = "2026-12-18", important = true, order = -1.5,
                    createdBy = "u1", createdAt = 1, updatedAt = 110,
                ),
            ),
            categories = mapOf("c1" to Category("c1", "未分類", 0.0)),
            pending = mapOf("t1" to setOf(Field.DONE, Field.IMPORTANT)),
            pendingCategories = mapOf("c1" to setOf(CategoryField.NAME)),
            opSeq = 7,
            pendingSeq = mapOf("t1" to 6L),
            pendingCategorySeq = mapOf("c1" to 7L),
            grace = mapOf("t1" to GraceMark(until = 200, sortDone = false, sortImportant = false, sortDoneAt = null)),
            settings = DeviceSettings(
                sortModes = mapOf(
                    ViewTarget.Mine to SortMode.TITLE_DESC,
                    ViewTarget.Important to SortMode.MANUAL,
                    ViewTarget.OfCategory("c1") to SortMode.TITLE_ASC,
                ),
                graceSeconds = 3,
                lastCategoryId = "c1",
                widgetTargets = mapOf(1 to ViewTarget.Mine, 2 to ViewTarget.Important, 3 to ViewTarget.OfCategory("c1")),
                widgetTransparency = 40,
                relativeDays = false,
                dueNotice = false,
                dueNoticeHour = 20,
                assignedNotice = false,
                noticePermissionAsked = true,
            ),
            dueCheckedOn = "2026-12-18",
        )
        assertEquals(state, read(write(state)))
    }

    @Test
    fun readsOldFilesWithUnknownOrMissingFields() {
        // 将来の版が足した項目は無視し、ない項目は既定値で補う
        val s = read("""{"uid":"u1","futureField":1,"todos":{"t1":{"id":"t1","categoryId":"c1","title":"x","later":true}},"pending":{"t1":["done"]}}""")
        assertEquals("u1", s.uid)
        assertEquals(TodoItem(id = "t1", categoryId = "c1", title = "x"), s.todos["t1"])
        assertEquals(DeviceSettings(), s.settings)
        // 未送信の操作に番号が無い版の記録も失わない
        assertEquals(mapOf("t1" to setOf(Field.DONE)), s.pending)
        assertEquals(emptyMap<String, Long>(), s.pendingSeq)
    }

    @Test
    fun readsTheRemovedAllTargetAsMineWithoutLosingTheRest() {
        // 「すべて」を選べた版の保存ファイル。読めないと、未送信の操作の記録まで消える
        val all = """{"type":"jp.yoh.android.familytodo.data.ViewTarget.All"}"""
        val category = """{"type":"jp.yoh.android.familytodo.data.ViewTarget.OfCategory","categoryId":"c1"}"""
        val s = read("""{"uid":"u1","pending":{"t1":["done"]},"settings":{"graceSeconds":3,"widgetTargets":{"1":$all,"2":$category}}}""")
        assertEquals(mapOf(1 to ViewTarget.Mine, 2 to ViewTarget.OfCategory("c1")), s.settings.widgetTargets)
        assertEquals(3, s.settings.graceSeconds)
        assertEquals(mapOf("t1" to setOf(Field.DONE)), s.pending)
    }

    @Test
    fun sharedSortModeOfOldFilesIsCopiedToEveryExistingTarget() {
        // 並べ方が全タブ共通だった版の保存ファイル
        val s = read(
            """{"uid":"u1","categories":{"c1":{"id":"c1","name":"買物"}},"pending":{"t1":["done"]},"settings":{"sortMode":"TITLE_ASC","graceSeconds":3}}""",
        )
        for (target in listOf(ViewTarget.Mine, ViewTarget.Important, ViewTarget.OfCategory("c1"))) {
            assertEquals(SortMode.TITLE_ASC, s.settings.sortMode(target))
        }
        assertEquals(3, s.settings.graceSeconds)
        assertEquals(mapOf("t1" to setOf(Field.DONE)), s.pending)

        // あとから追加したカテゴリは手動順で始まり、保存して読み直しても変わらない。手動順に戻したタブも戻ったまま
        val later = read(
            write(s.copy(categories = s.categories + ("c2" to Category("c2", "家事"))).withSortMode(ViewTarget.Mine, SortMode.MANUAL)),
        )
        assertEquals(SortMode.MANUAL, later.settings.sortMode(ViewTarget.OfCategory("c2")))
        assertEquals(SortMode.MANUAL, later.settings.sortMode(ViewTarget.Mine))
        assertEquals(SortMode.TITLE_ASC, later.settings.sortMode(ViewTarget.OfCategory("c1")))
    }

    @Test
    fun brokenFileIsReportedAsCorruption() {
        // CorruptionException なら LocalStore が空の状態に置き換え、サーバーから取り直す
        assertThrows(CorruptionException::class.java) { read("{not json") }
    }
}

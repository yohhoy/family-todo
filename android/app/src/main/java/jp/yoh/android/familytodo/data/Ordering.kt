package jp.yoh.android.familytodo.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 一覧の中での位置づけ（設計書7章）。宣言の順に、上から並べる */
enum class TodoGroup {
    OVERDUE, IMPORTANT, OTHER, DONE;

    /** 手動で並べ替えられるか。期限切れは期限日、完了済は完了日時の順に自動で並ぶ */
    val reorderable: Boolean get() = this == IMPORTANT || this == OTHER
}

data class TodoRow(val todo: TodoItem, val group: TodoGroup)

enum class DueStatus { NONE, OVERDUE, TODAY, LATER }

/**
 * 一覧とウィジェットに出す TODO と、その並び（設計書4章・7章）。
 * 絞り込みと並べ替えはすべて端末内のデータで行う（設計書13章）。
 */
object Ordering {

    /** タイトルは端末の言語設定に合わせた辞書順で比べる（設計書7章） */
    fun titleComparator(): Comparator<String> {
        val collator = java.text.Collator.getInstance()
        return Comparator { a, b -> collator.compare(a, b) }
    }

    /** 手動順。order が同じものは作成時刻の古い順（設計書13章） */
    val manualOrder: Comparator<TodoItem> = compareBy({ it.order }, { it.createdAt }, { it.id })

    /** 時刻 [ms] の、[zone] での日付 */
    fun dateOf(ms: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    fun startOfDay(today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Long =
        today.atStartOfDay(zone).toInstant().toEpochMilli()

    fun dueStatus(dueDate: String?, today: LocalDate): DueStatus {
        if (dueDate == null) return DueStatus.NONE
        val t = today.toString() // "YYYY-MM-DD" は文字列のまま比べても日付順になる（設計書13章）
        return when {
            dueDate < t -> DueStatus.OVERDUE
            dueDate == t -> DueStatus.TODAY
            else -> DueStatus.LATER
        }
    }

    /** [grace] は猶予期間中の印（無ければ null）。重要を外した直後の行を「重要」に残すために使う（設計書6章） */
    private fun matches(todo: TodoItem, target: ViewTarget, uid: String?, grace: GraceMark?): Boolean = when (target) {
        ViewTarget.Mine -> uid != null && todo.assigneeUid == uid
        ViewTarget.Important -> todo.important || grace?.sortImportant == true
        is ViewTarget.OfCategory -> todo.categoryId == target.categoryId
    }

    /**
     * 表示する行。未完了は「期限切れ → 重要 → その他」、各グループ内は [target] で選んだ並べ方の順。
     * ただし期限切れは、並べ方によらず期限日の古い順（同じ日のものは並べ方の順）。
     * その下に今日完了したものを完了が新しい順に並べる。
     * 猶予期間中の TODO は、切り替える前の値で並べて元の位置に残す。
     */
    fun rows(
        state: LocalState,
        target: ViewTarget,
        today: LocalDate,
        now: Long,
        titleComparator: Comparator<String>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<TodoRow> {
        val startOfToday = startOfDay(today, zone)

        class Keyed(val todo: TodoItem, val done: Boolean, val important: Boolean, val doneAt: Long?)

        // 完了済は、完了した日のうちだけ出す（設計書6章）
        fun isShown(done: Boolean, doneAt: Long?) = !done || (doneAt ?: Long.MAX_VALUE) >= startOfToday

        val keyed = state.todos.values
            .asSequence()
            .filter { !it.deleted }
            .mapNotNull { t ->
                val g = state.grace[t.id]?.takeIf { it.until > now }
                if (!matches(t, target, state.uid, g)) return@mapNotNull null
                if (g != null) Keyed(t, g.sortDone, g.sortImportant, g.sortDoneAt) else Keyed(t, t.done, t.important, t.doneAt)
            }
            .filter { isShown(it.done, it.doneAt) || isShown(it.todo.done, it.todo.doneAt) }
            .toList()

        val manual = compareBy<Keyed, TodoItem>(manualOrder) { it.todo }
        val within: Comparator<Keyed> = when (state.settings.sortMode(target)) {
            SortMode.MANUAL -> manual
            SortMode.TITLE_ASC -> compareBy<Keyed, String>(titleComparator) { it.todo.title }.then(manual)
            SortMode.TITLE_DESC -> compareByDescending<Keyed, String>(titleComparator) { it.todo.title }.then(manual)
        }

        fun groupOf(k: Keyed): TodoGroup = when {
            k.done -> TodoGroup.DONE
            dueStatus(k.todo.dueDate, today) == DueStatus.OVERDUE -> TodoGroup.OVERDUE
            k.important -> TodoGroup.IMPORTANT
            else -> TodoGroup.OTHER
        }

        fun orderIn(group: TodoGroup): Comparator<Keyed> = when (group) {
            TodoGroup.OVERDUE -> compareBy<Keyed> { it.todo.dueDate }.then(within)
            TodoGroup.IMPORTANT, TodoGroup.OTHER -> within
            TodoGroup.DONE -> compareByDescending<Keyed> { it.doneAt ?: Long.MAX_VALUE }.then(manual)
        }

        val byGroup = keyed.groupBy(::groupOf)
        return TodoGroup.entries.flatMap { group ->
            byGroup[group].orEmpty().sortedWith(orderIn(group)).map { TodoRow(it.todo, group) }
        }
    }

    /** 新規登録した TODO の order。今の最小値より1小さくして、属するグループの先頭に入れる（設計書13章） */
    fun orderForNew(state: LocalState): Double =
        (state.todos.values.filter { !it.deleted && !it.done }.minOfOrNull { it.order } ?: 1.0) - 1.0

    /** 前後2件の中間の order。差が小さすぎて中間を取れないときは null（全件を振り直す） */
    fun orderBetween(prev: Double?, next: Double?): Double? = when {
        prev == null && next == null -> 0.0
        prev == null -> next!! - 1.0
        next == null -> prev + 1.0
        else -> {
            val mid = (prev + next) / 2
            if (next - prev < 1e-6 || mid <= prev || mid >= next) null else mid
        }
    }

    /** 全件の order を等間隔に振り直す。[ordered] は今の手動順 */
    fun renumber(ordered: List<TodoItem>): Map<String, Double> =
        ordered.mapIndexed { i, t -> t.id to i.toDouble() }.toMap()

    /** 猶予期間を付ける。すでに期間中なら、最初に切り替える前の値を引き継ぐ */
    fun graceFor(prev: TodoItem, existing: GraceMark?, now: Long, graceSeconds: Int): GraceMark? {
        if (graceSeconds <= 0) return null
        val until = now + graceSeconds * 1000L
        return if (existing != null && existing.until > now) {
            existing.copy(until = until)
        } else {
            GraceMark(until, prev.done, prev.important, prev.doneAt)
        }
    }
}

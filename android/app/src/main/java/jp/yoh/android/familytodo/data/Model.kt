package jp.yoh.android.familytodo.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 文字数の上限（設計書3章・13章・14章）。入力欄でもこの文字数で止める */
object Limits {
    const val TITLE = 50
    const val NOTE = 200
    const val CATEGORY_NAME = 30
    const val NICKNAME = 20
    const val MAX_GRACE_SECONDS = 10
    const val DEFAULT_GRACE_SECONDS = 5
    const val MAX_WIDGET_TRANSPARENCY = 80
    /** 期限のお知らせの時刻（時）。遅れて日付をまたがないよう、夜遅くは選べない（設計書9章） */
    const val MIN_NOTICE_HOUR = 5
    const val MAX_NOTICE_HOUR = 21
    const val DEFAULT_NOTICE_HOUR = 8
    const val WIDGET_TRANSPARENCY_STEP = 10
    /** 文字の後ろが透ける割合（%）の上限。背景の透過度がこれを超えたら、下地を敷いて補う（設計書5章） */
    const val MAX_WIDGET_TEXT_TRANSPARENCY = 30
    /**
     * ウィジェットに出す TODO の件数の上限（設計書5章・15章）。全行をまとめて OS に送るので、
     * 多すぎると転送の上限を超え、更新が丸ごと捨てられる。行に出すものを増やしたら、測り直す
     */
    const val WIDGET_ROWS = 50
}

/** ウィジェットの背景の透過度（%）を、選べる値（0〜80 の 10 刻み）のうち最も近いものにする（設計書5章） */
fun normalizeWidgetTransparency(percent: Int): Int {
    val inRange = percent.coerceIn(0, Limits.MAX_WIDGET_TRANSPARENCY)
    return (inRange + Limits.WIDGET_TRANSPARENCY_STEP / 2) / Limits.WIDGET_TRANSPARENCY_STEP * Limits.WIDGET_TRANSPARENCY_STEP
}

/** 上限を超える入力は受け付けない（設計書3章）。上限をまたぐ絵文字は、半分に切ると壊れた文字になるので丸ごと落とす */
fun String.limit(max: Int): String {
    val cut = take(max)
    return if (cut.length < length && cut.lastOrNull()?.isHighSurrogate() == true) cut.dropLast(1) else cut
}

/** Firestore の families/{familyId}/todos/{todoId}（設計書13章）。時刻はエポックミリ秒 */
@Serializable
data class TodoItem(
    val id: String,
    val categoryId: String,
    val title: String,
    val note: String = "",
    val done: Boolean = false,
    val doneAt: Long? = null,
    val assigneeUid: String? = null,
    /** 期限日 "YYYY-MM-DD" */
    val dueDate: String? = null,
    val important: Boolean = false,
    val order: Double = 0.0,
    val deleted: Boolean = false,
    val createdBy: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
) {
    /** メモの印を出すか。空白と改行だけのメモは、無いものとして扱う（設計書7章） */
    val hasNote: Boolean get() = note.isNotBlank()
}

/** families/{familyId}/categories/{categoryId} */
@Serializable
data class Category(
    val id: String,
    val name: String,
    val order: Double = 0.0,
    val deleting: Boolean = false,
)

/** 並べ方（設計書7章）。表示対象ごとに選び、端末に保存する */
@Serializable
enum class SortMode { MANUAL, TITLE_ASC, TITLE_DESC }

/** 一覧・ウィジェットの表示対象（設計書4章・5章） */
@Serializable
sealed interface ViewTarget {
    @Serializable
    data object Mine : ViewTarget

    /** 重要マークの付いた TODO。割当者とカテゴリは問わない */
    @Serializable
    data object Important : ViewTarget

    @Serializable
    data class OfCategory(val categoryId: String) : ViewTarget

    companion object {
        /** 対象が決まっていないか、選べなくなったときの表示対象 */
        val DEFAULT: ViewTarget get() = Mine
    }
}

/** 追加シートのカテゴリの初期値。カテゴリを表示中ならそのカテゴリ（設計書6章） */
val ViewTarget.initialCategoryId: String?
    get() = (this as? ViewTarget.OfCategory)?.categoryId

/** 追加シートの割当者の初期値。「自分の担当」を表示中なら自分（設計書6章） */
fun ViewTarget.initialAssigneeUid(myUid: String?): String? = if (this == ViewTarget.Mine) myUid else null

/** 追加する TODO に最初から重要マークを付けるか。「重要」を表示中なら付ける（設計書6章） */
val ViewTarget.initialImportant: Boolean
    get() = this == ViewTarget.Important

/**
 * 完了・重要を切り替えた直後の猶予期間（設計書6章）。
 * 期間中は、切り替える前の値（sortDone など）で並べ、行をその場に残す。
 */
@Serializable
data class GraceMark(
    val until: Long,
    val sortDone: Boolean,
    val sortImportant: Boolean,
    val sortDoneAt: Long?,
)

/** 端末ごとの設定 */
@Serializable
data class DeviceSettings(
    /** 並べ方が全タブ共通だった版の値。読むときに [sortModes] へ写すので、ほかでは使わない（[withSortModePerTarget]） */
    @SerialName("sortMode")
    val legacySortMode: SortMode = SortMode.MANUAL,
    /** 表示対象ごとの並べ方。無い対象は手動順 */
    val sortModes: Map<ViewTarget, SortMode> = emptyMap(),
    val graceSeconds: Int = Limits.DEFAULT_GRACE_SECONDS,
    /** 「自分の担当」「重要」から追加するときのカテゴリ（設計書6章） */
    val lastCategoryId: String? = null,
    /** ウィジェットごとの表示対象。キーは appWidgetId */
    val widgetTargets: Map<Int, ViewTarget> = emptyMap(),
    /** ウィジェットの背景の透過度（%）。0 は透かさない。すべてのウィジェットで共通（設計書5章） */
    val widgetTransparency: Int = 0,
    /** 昨日・今日・明日の日付を、その言葉で出す（設計書7章） */
    val relativeDays: Boolean = true,
    /** 期限のお知らせと、その時刻（時）。担当のお知らせ（設計書9章） */
    val dueNotice: Boolean = true,
    val dueNoticeHour: Int = Limits.DEFAULT_NOTICE_HOUR,
    val assignedNotice: Boolean = true,
    /** 通知の許可を求めたことがある。求めるのは1回だけ */
    val noticePermissionAsked: Boolean = false,
) {
    /** [target] の並べ方。一覧のタブと、同じ対象のウィジェットで共通（設計書7章） */
    fun sortMode(target: ViewTarget): SortMode = sortModes[target] ?: SortMode.MANUAL

    /** ウィジェットの表示対象 */
    fun widgetTarget(appWidgetId: Int): ViewTarget = widgetTargets[appWidgetId] ?: ViewTarget.DEFAULT

    /** ウィジェットの背景の不透明度（1 は透かさない） */
    val widgetBackgroundAlpha: Float
        get() = (100 - normalizeWidgetTransparency(widgetTransparency)) / 100f

    /**
     * 文字の後ろに敷く下地の不透明度（0 は敷かない）。
     * 透けた背景に重ねたとき、合わせて [Limits.MAX_WIDGET_TEXT_TRANSPARENCY] だけ透ける濃さにする
     */
    val widgetPlateAlpha: Float
        get() {
            val transparency = normalizeWidgetTransparency(widgetTransparency)
            if (transparency <= Limits.MAX_WIDGET_TEXT_TRANSPARENCY) return 0f
            return 1f - Limits.MAX_WIDGET_TEXT_TRANSPARENCY / transparency.toFloat()
        }
}

/**
 * 端末内に保存する状態のすべて（DataStore に JSON で保存）。
 * アプリとウィジェットはここから描画し、Firestore へは直接見に行かない（設計書11章）。
 */
@Serializable
data class LocalState(
    val uid: String? = null,
    val familyId: String? = null,
    /** 自分が家族のメンバーでなくなった（家族ドキュメントを読めない） */
    val notMember: Boolean = false,
    /** FCM のトピック family_{familyId} に登録済みの家族 */
    val topicFamilyId: String? = null,
    val memberUids: List<String> = emptyList(),
    val memberNames: Map<String, String> = emptyMap(),
    /** 最後に取得したときの families/{familyId}.changedAt */
    val changedAt: Long? = null,
    /** 差分取得の基準時刻 = これまでに受け取った TODO の updatedAt の最大値 */
    val cursor: Long? = null,
    /** 最後にサーバーと突き合わせた時刻（25日を過ぎたら全件を取り直す） */
    val lastSyncAt: Long = 0,
    val todos: Map<String, TodoItem> = emptyMap(),
    val categories: Map<String, Category> = emptyMap(),
    /** 未送信の操作。TODO の ID ごとに、自分が変えた項目名（設計書11章「即応性と通信量の改善」の1） */
    val pending: Map<String, Set<String>> = emptyMap(),
    /** 未送信のカテゴリの追加・名前の変更・並べ替え。形は [pending] と同じ */
    val pendingCategories: Map<String, Set<String>> = emptyMap(),
    /** 未送信の操作に付ける番号の、これまでの最大値。操作のたびに増やし、戻さない */
    val opSeq: Long = 0,
    /** [pending] の TODO ごとの、最後の操作の番号。突き合わせの途中に次の操作があったかを見分ける */
    val pendingSeq: Map<String, Long> = emptyMap(),
    /** [pendingCategories] のカテゴリごとの、最後の操作の番号 */
    val pendingCategorySeq: Map<String, Long> = emptyMap(),
    val grace: Map<String, GraceMark> = emptyMap(),
    val settings: DeviceSettings = DeviceSettings(),
    /** 期限のお知らせを最後に判定した日 "YYYY-MM-DD"。同じ日に2回出さない（設計書15章） */
    val dueCheckedOn: String? = null,
) {
    /** 表示に使うカテゴリ（削除中を含む）。order、名前の順 */
    val sortedCategories: List<Category>
        get() = categories.values.sortedWith(compareBy<Category>({ it.order }, { it.name }, { it.id }))

    /** 選べるカテゴリ（削除中を除く） */
    val selectableCategories: List<Category>
        get() = sortedCategories.filter { !it.deleting }

    /**
     * 追加シートのカテゴリの初期値（設計書6章）。開いた場所のカテゴリ、最後に使ったカテゴリ、先頭のカテゴリの順に、
     * 選べるものを使う
     */
    fun categoryIdForNew(initialCategoryId: String?): String? {
        val selectable = selectableCategories.map { it.id }
        return listOf(initialCategoryId, settings.lastCategoryId).firstOrNull { it in selectable } ?: selectable.firstOrNull()
    }

    /** 一覧のタブとウィジェットで選べる表示対象: 自分の担当、重要、各カテゴリ（設計書4章・5章） */
    val viewTargets: List<ViewTarget>
        get() = listOf(ViewTarget.Mine, ViewTarget.Important) + selectableCategories.map { ViewTarget.OfCategory(it.id) }

    /** 一覧に出す対象。選んだ対象が、カテゴリの削除などで選べなくなっていれば「自分の担当」（設計書4章） */
    fun shownTarget(selected: ViewTarget): ViewTarget = if (selected in viewTargets) selected else ViewTarget.DEFAULT

    fun memberName(uid: String?): String? = when {
        uid == null -> null
        uid in memberUids -> memberNames[uid] ?: "?"
        else -> LEFT_MEMBER
    }

    companion object {
        const val LEFT_MEMBER = "（退出したメンバー）"
    }
}

/** カテゴリの Firestore のフィールド名 */
object CategoryField {
    const val NAME = "name"
    const val ORDER = "order"
    const val DELETING = "deleting"
    const val CREATED_BY = "createdBy"
    const val CREATED_AT = "createdAt"
    const val UPDATED_AT = "updatedAt"
}

/** 項目名（未送信の操作の記録と、Firestore のフィールド名に使う） */
object Field {
    const val CATEGORY_ID = "categoryId"
    const val TITLE = "title"
    const val NOTE = "note"
    const val DONE = "done"
    const val DONE_AT = "doneAt"
    const val ASSIGNEE = "assigneeUid"
    const val DUE_DATE = "dueDate"
    const val IMPORTANT = "important"
    const val ORDER = "order"
    const val DELETED = "deleted"
    const val DELETED_AT = "deletedAt"
    const val CREATED_BY = "createdBy"
    const val CREATED_AT = "createdAt"
    const val UPDATED_AT = "updatedAt"
}

/** [target] の並べ方を選んだ状態。案内を出しているあいだに消えたカテゴリの分は残さない（設計書7章） */
fun LocalState.withSortMode(target: ViewTarget, mode: SortMode): LocalState =
    if (target is ViewTarget.OfCategory && target.categoryId !in categories) {
        this
    } else {
        copy(settings = settings.copy(sortModes = settings.sortModes + (target to mode)))
    }

/**
 * 並べ方が全タブ共通だった版の値を、今あるすべての表示対象へ写す（設計書15章）。
 * 元の値は手動順に戻し、あとから追加されたカテゴリに効かないようにする
 */
fun LocalState.withSortModePerTarget(): LocalState {
    val legacy = settings.legacySortMode
    if (legacy == SortMode.MANUAL) return this
    val targets = listOf(ViewTarget.Mine, ViewTarget.Important) + categories.keys.map { ViewTarget.OfCategory(it) }
    return copy(
        settings = settings.copy(
            legacySortMode = SortMode.MANUAL,
            sortModes = targets.associateWith { legacy } + settings.sortModes,
        ),
    )
}

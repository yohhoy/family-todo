package jp.yoh.android.familytodo.sync

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import java.time.ZoneId
import jp.yoh.android.familytodo.data.Category
import jp.yoh.android.familytodo.data.Field
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.LocalStore
import jp.yoh.android.familytodo.data.Ordering
import jp.yoh.android.familytodo.data.Refs
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.isOffline
import jp.yoh.android.familytodo.data.isPermissionDenied
import jp.yoh.android.familytodo.data.toCategory
import jp.yoh.android.familytodo.data.toTimestamp
import jp.yoh.android.familytodo.data.toTodo
import jp.yoh.android.familytodo.data.withFieldsOf
import jp.yoh.android.familytodo.notice.newlyAssigned
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

sealed interface SyncResult {
    /** changed: TODO かカテゴリを読み直した */
    data class Ok(val changed: Boolean) : SyncResult
    data object Offline : SyncResult
    data object NotSignedIn : SyncResult
    data object NoFamily : SyncResult
    data object NotMember : SyncResult
    data class Failed(val error: Throwable) : SyncResult
}

/**
 * サーバーからの取得（設計書11章）。起動時、FCM を受けたとき、1時間おきの定期更新、手動更新のどれも、この1つの処理で行う。
 *
 * 1. 家族ドキュメントを1件読む（メンバーとニックネームもここから取る）
 * 2. changedAt が前回と同じなら、端末内のデータで描き直すだけ
 * 3. 変わっていればカテゴリを全件、TODO は基準時刻以降に更新された分だけを読む
 *    （初回と、25日以上更新していない端末は全件を取り直す）
 */
class SyncEngine(
    private val store: LocalStore,
    private val db: () -> FirebaseFirestore,
    private val auth: () -> FirebaseAuth,
    private val clock: () -> Long = System::currentTimeMillis,
    private val isOnline: () -> Boolean = { true },
    /** FCM のトピックに登録し、終わるまで待つ */
    private val subscribe: suspend (topic: String) -> Unit,
    /** 家族が自分を割当者にした TODO が見つかった（設計書9章） */
    private val onAssigned: (List<TodoItem>) -> Unit = {},
) {
    private val mutex = Mutex()

    suspend fun sync(forceFull: Boolean = false): SyncResult = mutex.withLock {
        if (!isOnline()) {
            Log.w(TAG, "sync offline: no network")
            return@withLock SyncResult.Offline
        }
        try {
            // オフラインのとき、サーバー指定の読み取りがすぐに失敗せず待ち続けることがある。
            // 待ち続けると次の取得もこのロックで止まるので、時間で打ち切ってオフライン扱いにする
            withTimeoutOrNull(SYNC_TIMEOUT_MS) { doSync(forceFull) } ?: SyncResult.Offline.also {
                Log.w(TAG, "sync timed out")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when {
                e.isOffline -> {
                    Log.w(TAG, "sync offline: server unavailable")
                    SyncResult.Offline
                }
                else -> {
                    Log.w(TAG, "sync failed: ${e.javaClass.simpleName}")
                    SyncResult.Failed(e)
                }
            }
        }
    }

    /** サインインした人の家族 ID を users/{uid} から得る */
    suspend fun resolveFamilyId(uid: String): String? = try {
        Refs.user(db(), uid).get(Source.SERVER).await().getString("familyId")
    } catch (e: Exception) {
        if (e.isOffline) Refs.user(db(), uid).get(Source.CACHE).await().getString("familyId") else throw e
    }

    private suspend fun doSync(forceFull: Boolean): SyncResult {
        val uid = auth().currentUser?.uid ?: return SyncResult.NotSignedIn
        val firestore = db()
        var state = store.current()
        if (state.uid != uid) state = store.update { it.forUser(uid) }
        val familyId = state.familyId ?: resolveFamilyId(uid)?.also { fid ->
            store.update { it.copy(familyId = fid, notMember = false) }
        } ?: return SyncResult.NoFamily

        // 1. 家族ドキュメント
        val family = try {
            Refs.family(firestore, familyId).get(Source.SERVER).await()
        } catch (e: Exception) {
            if (e.isPermissionDenied) return markNotMember()
            throw e
        }
        @Suppress("UNCHECKED_CAST")
        val memberUids = (family.get("memberUids") as? List<String>).orEmpty()
        if (!family.exists() || uid !in memberUids) return markNotMember()
        @Suppress("UNCHECKED_CAST")
        val memberNames = (family.get("memberNames") as? Map<String, String>).orEmpty()
        val changedAt = family.getTimestamp("changedAt")?.toDate()?.time

        val now = clock()
        val cursor = state.cursor
        val needFull = forceFull || cursor == null || state.needsFullFetch(now)
        if (!needFull && changedAt != null && changedAt == state.changedAt) {
            // 2. 変更なし。メンバーだけ反映し、日付の変わり目の処理（完了済の非表示）は描画側で行う
            store.update { it.unchanged(memberUids, memberNames, now) }
            ensureTopic(familyId)
            return SyncResult.Ok(changed = false)
        }

        // 3. カテゴリは件数が少ないので全件
        val categories = Refs.categories(firestore, familyId).get(Source.SERVER).await()
            .documents.mapNotNull { it.toCategory() }.associateBy { it.id }

        val todosRef = Refs.todos(firestore, familyId)
        val docs: List<DocumentSnapshot>
        if (needFull) {
            val startOfToday = Ordering.startOfDay(Ordering.dateOf(now))
            val undone = todosRef.whereEqualTo(Field.DONE, false).get(Source.SERVER).await()
            // 複合インデックス (done 昇順, doneAt 降順) に合わせて doneAt の新しい順に並べる（設計書13章）
            val doneToday = todosRef.whereEqualTo(Field.DONE, true)
                .whereGreaterThanOrEqualTo(Field.DONE_AT, startOfToday.toTimestamp())
                .orderBy(Field.DONE_AT, Query.Direction.DESCENDING)
                .get(Source.SERVER).await()
            docs = undone.documents + doneToday.documents
        } else {
            // 基準時刻「以上」で絞り、同じ時刻の取りこぼしを防ぐ（重複は ID で除かれる）
            docs = todosRef.whereGreaterThanOrEqualTo(Field.UPDATED_AT, cursor.toTimestamp())
                .get(Source.SERVER).await().documents
        }

        // サーバー指定の読み取りでも、端末の未送信の書き込みは重なって返る
        val unsentIds = docs.filter { it.metadata.hasPendingWrites() }.map { it.id }.toSet()
        val todos = docs.mapNotNull { it.toTodo() }
        var assigned = emptyList<TodoItem>()
        store.update { before ->
            before.merged(Fetched(memberUids, memberNames, changedAt, categories, todos, full = needFull, unsentIds), now).also {
                // 全件を取り直したときは、前から担当だったものと見分けられないので知らせない（設計書9章）
                assigned = if (needFull) emptyList() else newlyAssigned(before, it)
            }
        }
        if (assigned.isNotEmpty()) onAssigned(assigned)
        ensureTopic(familyId)
        return SyncResult.Ok(changed = true)
    }

    private suspend fun markNotMember(): SyncResult {
        store.update { it.copy(notMember = true, familyId = null) }
        return SyncResult.NotMember
    }

    /**
     * 家族のトピックに登録する。取得が済んでから行い、終わらなければ10秒で打ち切る
     * （Google Play 開発者サービスが応答しないと、完了の知らせが来ないことがある）。
     * 失敗しても次の取得でやり直し、届かない分は定期更新で補う。
     */
    private suspend fun ensureTopic(familyId: String) {
        if (store.current().topicFamilyId == familyId) return
        try {
            val done = finishesWithin(TOPIC_TIMEOUT_MS) { subscribe(Refs.topic(familyId)) }
            if (done) store.update { it.copy(topicFamilyId = familyId) } else Log.w(TAG, "topic subscription timed out")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "topic subscription failed: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        private const val TAG = "SyncEngine"
        /** 物理削除（30日）より早めに全件を取り直し、削除を取りこぼさない（設計書11章） */
        const val FULL_REFETCH_AFTER_MS = 25L * 24 * 3600 * 1000
        private const val TOPIC_TIMEOUT_MS = 10_000L
        /** 1回の取得の上限。トピック登録の待ち（10秒）を含めても収まる長さにする */
        const val SYNC_TIMEOUT_MS = 30_000L
    }
}

/** [block] が [timeoutMs] のうちに終わったか。終わらなければ打ち切って false を返す */
internal suspend fun finishesWithin(timeoutMs: Long, block: suspend () -> Unit): Boolean =
    withTimeoutOrNull(timeoutMs) {
        block()
        true
    } ?: false

/** 昨日以前に完了した TODO と、期限の切れた猶予期間を端末内から除く。「今日」は [now] の [zone] での日付 */
fun LocalState.pruned(now: Long, zone: ZoneId = ZoneId.systemDefault()): LocalState {
    val startOfToday = Ordering.startOfDay(Ordering.dateOf(now, zone), zone)
    val keep = todos.filterValues { t ->
        !t.done || (t.doneAt ?: Long.MAX_VALUE) >= startOfToday || t.id in pending
    }
    return copy(todos = keep, grace = grace.filterValues { it.until > now })
}

/** 別のアカウントでサインインしたときは、端末内のデータを捨てる（端末の設定と、期限のお知らせを判定した日は残す） */
fun LocalState.forUser(uid: String): LocalState =
    if (this.uid == uid) this else LocalState(uid = uid, settings = settings, dueCheckedOn = dueCheckedOn)

/** 初回と、25日以上取得していない端末は全件を取り直す */
fun LocalState.needsFullFetch(now: Long): Boolean =
    cursor == null || now - lastSyncAt > SyncEngine.FULL_REFETCH_AFTER_MS

/** 家族の changedAt が前回と同じとき: メンバーだけ反映する */
fun LocalState.unchanged(
    memberUids: List<String>,
    memberNames: Map<String, String>,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): LocalState = copy(memberUids = memberUids, memberNames = memberNames, lastSyncAt = now, notMember = false).pruned(now, zone)

/** サーバーから読んだ内容。full なら todos は未完了と今日の完了の全件、そうでなければ基準時刻以降に更新された分 */
data class Fetched(
    val memberUids: List<String>,
    val memberNames: Map<String, String>,
    val changedAt: Long?,
    val categories: Map<String, Category>,
    val todos: List<TodoItem>,
    val full: Boolean,
    /** [todos] のうち、自分の未送信の書き込みが重なって返ってきたもの */
    val unsentIds: Set<String> = emptySet(),
)

/** 読んだ内容を端末内に取り込む */
fun LocalState.merged(f: Fetched, now: Long, zone: ZoneId = ZoneId.systemDefault()): LocalState {
    val merged = if (f.full) {
        f.todos.filter { !it.deleted }.associateBy { it.id }.toMutableMap()
    } else {
        val m = todos.toMutableMap()
        for (t in f.todos) if (t.deleted) m.remove(t.id) else m[t.id] = t
        m
    }
    // 未送信の操作がある TODO は、自分が変えた項目を端末内の値のまま残す。決着は送信後の突き合わせで付ける（設計書11章）
    for ((id, fields) in pending) {
        if (Field.DELETED in fields) {
            merged.remove(id)
            continue
        }
        val local = todos[id] ?: continue
        merged[id] = merged[id]?.withFieldsOf(local, fields) ?: local
    }
    // カテゴリも、未送信の追加と変更は端末内の値を残す
    val mergedCategories = f.categories.toMutableMap()
    for ((id, fields) in pendingCategories) {
        val local = categories[id] ?: continue
        mergedCategories[id] = mergedCategories[id]?.withFieldsOf(local, fields) ?: local
    }
    // 未送信の書き込みが重なった TODO の updatedAt は端末の時計による見積もりなので、基準時刻に使わない
    // （時計が進んでいると、その後の家族の変更を取りこぼす。設計書11章）
    val newest = f.todos.filter { it.id !in f.unsentIds }.maxOfOrNull { it.updatedAt } ?: 0L
    val cursor = maxOf(newest, if (f.full) 0L else cursor ?: 0L).takeIf { it > 0 } ?: f.changedAt
    return copy(
        notMember = false,
        memberUids = f.memberUids,
        memberNames = f.memberNames,
        changedAt = f.changedAt,
        cursor = cursor,
        lastSyncAt = now,
        todos = merged,
    ).withCategories(mergedCategories).pruned(now, zone)
}

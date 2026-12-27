package jp.yoh.android.familytodo.sync

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import java.util.concurrent.CopyOnWriteArrayList
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.data.Field
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.NewTodo
import jp.yoh.android.familytodo.data.TodoEdit
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.e2e.Backend
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.isOnline
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 実物の TodoRepository・SyncEngine・NotifyWorker・Firestore SDK に、ランダムな操作の列を流す。
 * 相手は Firestore エミュレータと手元の Worker。画面は通さない。scripts/monkey.sh から動かす（引数 randomSeeds があるときだけ動く）。
 *
 * 確かめること:
 * - 途中: 家族が触っていない項目は、端末内でいつも自分の最後の値のまま
 * - 落ち着いたあと: 未送信の記録が無く、端末内とサーバーが一致し、競合していない操作がサーバーに残っている
 */
@RunWith(AndroidJUnit4::class)
class RandomSyncTest {
    private val args = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val graph get() = context.graph
    private val background = CoroutineScope(Dispatchers.IO)

    private lateinit var familyId: String
    private lateinit var categoryId: String
    private lateinit var papa: Backend.User

    /** アプリが最後に書いた値: (TODO, 項目) → 値 */
    private val mine = HashMap<Pair<String, String>, Any?>()
    /** 家族が書いた (TODO, 項目) */
    private val theirs = HashSet<Pair<String, String>>()
    private val deleted = HashSet<String>()
    private val log = CopyOnWriteArrayList<String>()
    private var offline = false
    private var started = 0L
    private var counter = 0

    @After
    fun online() {
        if (args.getString(SEEDS) != null) goOnline()
    }

    @Test
    fun randomOperationsConverge() = runBlocking {
        val seeds = args.getString(SEEDS)
        assumeTrue("randomSeeds を渡したときだけ動かす", BuildConfig.USE_FIREBASE_EMULATORS && seeds != null)
        val steps = args.getString("randomSteps")?.toInt() ?: 25
        val failures = ArrayList<String>()
        for (seed in seeds!!.split(",").map { it.trim().toLong() }) {
            setUpFamily(seed) // 種ごとに新しい家族から始め、種を1つだけ指定しても同じ状態にする
            started = System.currentTimeMillis()
            val problem = round(Random(seed), steps)
            Log.i(TAG, "seed=$seed ${problem ?: "OK"} (${System.currentTimeMillis() - started}ms, ${log.size} steps)")
            if (problem != null) {
                failures += "seed=$seed: $problem\n  " + log.joinToString("\n  ")
                // 途中で止められても操作列が残るよう、すぐに出す
                failures.last().lines().forEach { Log.e(TAG, it) }
                if (failures.size >= 3) break
            }
        }
        if (failures.isNotEmpty()) {
            throw AssertionError(failures.joinToString("\n"))
        }
    }

    private suspend fun setUpFamily(seed: Long) {
        mine.clear(); theirs.clear(); deleted.clear(); log.clear(); counter = 0
        // 前の種の通知の作業が残っていると、エミュレータが消す処理に失敗することがある
        graph.auth().signOut()
        check(until(20_000) { runCatching { Backend.reset() }.isSuccess }) { "エミュレータを空にできない" }
        val token = JSONObject().put("sub", "random-$seed").put("email", "parent@example.com").put("email_verified", true).toString()
        graph.auth().signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
        familyId = graph.api.createFamily("ママ")
        // FCM のトピック登録はエミュレータで終わらず、取得のたびに10秒待つので、登録済みにしておく
        graph.store.update { it.forUser(FirebaseAuth.getInstance().currentUser!!.uid).copy(familyId = familyId, topicFamilyId = familyId) }
        check(graph.sync.sync(forceFull = true) is SyncResult.Ok)
        graph.repo.setGraceSeconds(0)
        categoryId = Backend.list("families/$familyId/categories").entries.minBy { (it.value["order"] as Number).toDouble() }.key
        val me = FirebaseAuth.getInstance().currentUser!!
        val meUser = Backend.User(me.uid, Tasks.await(me.getIdToken(false)).token!!)
        papa = Backend.signUp("papa@example.com")
        val code = Backend.worker("/invite", meUser, JSONObject()).getString("code")
        Backend.worker("/join", papa, JSONObject().put("code", code).put("nickname", "パパ"))
        graph.sync.sync(forceFull = true)
    }

    private suspend fun round(random: Random, steps: Int): String? {
        repeat(steps) {
            step(random)
            localProblem()?.let { return "途中で端末内の値が変わった: $it" }
            delay(if (random.nextInt(3) == 0) random.nextLong(50, 600) else random.nextLong(0, 30))
            localProblem()?.let { return "途中で端末内の値が変わった: $it" }
        }
        return settle()
    }

    private suspend fun step(random: Random) {
        val state = graph.store.current()
        val todo = state.todos.values.filter { it.id !in deleted }.sortedBy { it.title }.randomOrNull(random)
        val op = random.nextInt(100)
        when {
            todo == null || op < 12 -> {
                val title = "T${++counter}"
                val id = graph.repo.addTodo(NewTodo(title, categoryId))
                note("自分: 追加 $title ($id)")
                set(id, Field.TITLE, title); set(id, Field.NOTE, ""); set(id, Field.DONE, false)
                set(id, Field.IMPORTANT, false)
            }
            op < 24 -> edit(todo, TodoEdit(title = "T${++counter}"))
            op < 34 -> edit(todo, TodoEdit(note = "N${++counter}"))
            op < 52 -> {
                val before = expected(todo, Field.DONE) as Boolean
                graph.repo.toggleDone(todo.id)
                note("自分: 完了 ${!before} ${todo.title} (${todo.id})")
                set(todo.id, Field.DONE, !before)
            }
            op < 62 -> {
                val before = expected(todo, Field.IMPORTANT) as Boolean
                graph.repo.toggleImportant(todo.id)
                note("自分: 重要 ${!before} ${todo.title} (${todo.id})")
                set(todo.id, Field.IMPORTANT, !before)
            }
            op < 66 -> {
                graph.repo.deleteTodo(todo.id)
                note("自分: 削除 ${todo.title} (${todo.id})")
                deleted += todo.id
            }
            op < 72 -> {
                val title = "P${++counter}"
                Backend.addTodoAs(papa, familyId, categoryId, "papa$counter", title, order = -counter.toDouble())
                note("家族: 追加 $title")
            }
            op < 84 -> family(random, todo)
            op < 92 -> {
                note("取得を始める")
                background.launch { note("取得の結果 ${graph.sync.sync()}") }
            }
            offline -> { goOnline(); note("オンラインに戻す") }
            else -> { goOffline(); note("オフラインにする") }
        }
    }

    private suspend fun edit(todo: TodoItem, edit: TodoEdit) {
        graph.repo.editTodo(todo.id, edit)
        note("自分: 編集 ${edit.title ?: edit.note} ${todo.title} (${todo.id})")
        edit.title?.let { set(todo.id, Field.TITLE, it) }
        edit.note?.let { set(todo.id, Field.NOTE, it) }
    }

    /** 家族の操作。サーバーに届いていない TODO は家族には見えない */
    private fun family(random: Random, todo: TodoItem) {
        val server = Backend.get("families/$familyId/todos/${todo.id}") ?: return
        if (server["deleted"] == true) return
        val (what, field) = when (random.nextInt(5)) {
            0 -> "削除" to Field.DELETED
            1, 2 -> "重要" to Field.IMPORTANT
            else -> "順番" to Field.ORDER
        }
        // 書く前に「家族が触った」ことにする（途中の確認で、届いた値を食い違いと見なさないため）
        if (field == Field.DELETED) deleted += todo.id else theirs += todo.id to field
        val ok = runCatching {
            when (field) {
                Field.DELETED -> Backend.markDeletedAs(papa, familyId, todo.id)
                Field.IMPORTANT -> Backend.markImportantAs(papa, familyId, todo.id)
                else -> Backend.reorderTodoAs(papa, familyId, todo.id, random.nextInt(1000).toDouble())
            }
        }.isSuccess
        note("家族: $what ${todo.title} (${todo.id}) ${if (ok) "" else "拒否"}")
    }

    private fun set(id: String, field: String, value: Any?) { mine[id to field] = value }

    private fun expected(t: TodoItem, field: String): Any? =
        if ((t.id to field) in mine && (t.id to field) !in theirs) mine[t.id to field] else t.valueOf(field)

    /** 家族と競合していない自分の操作が、端末内に最後の値で残っているか */
    private suspend fun localProblem(): String? {
        val s = graph.store.current()
        for ((key, value) in mine) {
            val (id, field) = key
            if (id in deleted || key in theirs) continue
            val t = s.todos[id] ?: return "$id が端末内に無い（$field は $value のはず）"
            if (t.valueOf(field) != value) return "${t.title} ($id) の $field が ${t.valueOf(field)}（$value のはず）、未送信の記録 ${s.pending[id]}"
        }
        return null
    }

    /** つながった状態にして、未送信の操作が片付くのを待ち、端末内・サーバー・自分の操作を比べる */
    private suspend fun settle(): String? {
        goOnline()
        note("落ち着くのを待つ")
        if (!until(SETTLE_MS) { graph.store.current().pending.isEmpty() }) {
            return "未送信の記録が ${SETTLE_MS / 1000} 秒たっても残る: ${graph.store.current().pending}"
        }
        var result: SyncResult? = null
        var diff: String? = null
        val same = until(20_000) {
            result = graph.sync.sync()
            diff = difference(graph.store.current())
            diff == null
        }
        if (!same) {
            graph.sync.sync(forceFull = true)
            return "端末内とサーバーが一致しない（取得 $result）: $diff\n  全件を取り直したあと: ${difference(graph.store.current()) ?: "一致"}"
        }
        localProblem()?.let { return "一致したが、自分の操作が失われた: $it" }
        deleted.firstOrNull { id -> Backend.get("families/$familyId/todos/$id").let { it != null && it["deleted"] != true } }
            ?.let { return "削除した TODO がサーバーに残っている: $it" }
        return null
    }

    private fun difference(local: LocalState): String? {
        val all = Backend.list("families/$familyId/todos")
        check(all.size < 300) { "Backend.list は300件までしか読まない" }
        val server = all.filterValues { it["deleted"] != true }
        if (server.keys != local.todos.keys) {
            return "端末だけ ${local.todos.keys - server.keys}、サーバーだけ ${server.keys - local.todos.keys}"
        }
        for ((id, doc) in server) for (f in FIELDS) {
            val default: Any? = when (f) { Field.NOTE -> ""; Field.DONE, Field.IMPORTANT -> false; else -> null }
            val s = (doc[f] ?: default).let { if (it is Long) it.toDouble() else it }
            val l = local.todos.getValue(id).valueOf(f)
            if (s != l) return "$id の $f: 端末 $l、サーバー $s"
        }
        return null
    }

    private fun TodoItem.valueOf(field: String): Any? = when (field) {
        Field.TITLE -> title
        Field.NOTE -> note
        Field.DONE -> done
        Field.IMPORTANT -> important
        Field.ORDER -> order
        else -> error(field)
    }

    private suspend fun until(timeoutMs: Long, condition: suspend () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > end) return false
            delay(500)
        }
        return true
    }

    private suspend fun goOffline() {
        device.executeShellCommand("cmd connectivity airplane-mode enable")
        FirebaseFirestore.getInstance().disableNetwork().await()
        check(until(10_000) { !context.isOnline() }) { "オフラインにならない" }
        offline = true
    }

    private fun goOnline() = runBlocking {
        device.executeShellCommand("cmd connectivity airplane-mode disable")
        FirebaseFirestore.getInstance().enableNetwork().await()
        until(20_000) { context.isOnline() }
        offline = false
    }

    private fun note(text: String) { log += "${System.currentTimeMillis() - started}ms $text" }

    private companion object {
        const val TAG = "RandomSync"
        const val SEEDS = "randomSeeds"
        const val SETTLE_MS = 180_000L
        val FIELDS = listOf(Field.TITLE, Field.NOTE, Field.DONE, Field.IMPORTANT, Field.ORDER)
    }
}

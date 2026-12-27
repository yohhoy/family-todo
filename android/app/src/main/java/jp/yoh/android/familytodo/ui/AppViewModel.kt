package jp.yoh.android.familytodo.ui

import android.app.Activity
import android.app.Application
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Query
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.ApiException
import jp.yoh.android.familytodo.data.Field
import jp.yoh.android.familytodo.data.Invite
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.NewTodo
import jp.yoh.android.familytodo.data.NotReadyException
import jp.yoh.android.familytodo.data.Refs
import jp.yoh.android.familytodo.data.SortMode
import jp.yoh.android.familytodo.data.TodoEdit
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.data.toTodo
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.sync.SyncResult
import jp.yoh.android.familytodo.widget.Widgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * アプリとウィジェットから開くシートで共有する ViewModel。
 * 表示は端末内の状態（LocalStore）から作り、操作は TodoRepository に渡す。
 */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.graph
    private val repo = graph.repo

    /** null は DataStore の読み込み前 */
    val state: StateFlow<LocalState?> = graph.store.state.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _signedIn = MutableStateFlow(graph.auth().currentUser != null)
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    private val _resolving = MutableStateFlow(false)
    val resolving: StateFlow<Boolean> = _resolving.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _busy = MutableStateFlow(false)
    /** 家族の作成・参加、カテゴリ削除、招待コードの発行の最中 */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    private val _invite = MutableStateFlow<Invite?>(null)
    val invite: StateFlow<Invite?> = _invite.asStateFlow()

    val googleDisplayName: String? get() = graph.auth().currentUser?.displayName

    private fun say(resId: Int, vararg args: Any) {
        _messages.tryEmit(getApplication<Application>().getString(resId, *args))
    }

    private fun sayError(e: Throwable) {
        when (e) {
            is ApiException -> ERROR_MESSAGES[e.code]?.let { say(it) } ?: say(R.string.error_generic, e.code)
            is NotReadyException -> say(R.string.not_ready)
            else -> say(R.string.error_generic, e.javaClass.simpleName)
        }
    }

    private var started = false

    /**
     * 画面を作るたびに呼ぶ。画面の回転では ViewModel が残るので何もしない。
     * OS がプロセスを終了させたあとに戻ったときは、保存された状態があっても ViewModel は新しいので、起動時と同じく取得する
     */
    fun startOnce() {
        if (started) return
        started = true
        start()
    }

    /** 起動時とサインインのあと: 家族が分かっていれば同期、分からなければ users/{uid} から探す */
    private fun start() {
        if (!_signedIn.value) return
        viewModelScope.launch {
            val s = graph.store.current()
            if (s.familyId == null) _resolving.value = true
            val r = graph.sync.sync()
            _resolving.value = false
            if (r is SyncResult.Ok) Widgets.updateAll(getApplication())
        }
    }

    // ----- サインインと家族 -----

    fun signIn(activity: Activity) {
        viewModelScope.launch {
            try {
                val clientIdRes = activity.resources.getIdentifier("default_web_client_id", "string", activity.packageName)
                check(clientIdRes != 0) { "default_web_client_id missing: put google-services.json in android/app/" }
                val option = GetSignInWithGoogleOption.Builder(activity.getString(clientIdRes)).build()
                val result = CredentialManager.create(activity)
                    .getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build())
                val cred = result.credential
                check(cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL)
                signInWithGoogleIdToken(GoogleIdTokenCredential.createFrom(cred.data).idToken)
            } catch (e: GetCredentialCancellationException) {
                // 利用者が閉じた
            } catch (e: NoCredentialException) {
                // 端末に Google アカウントが無い
                say(R.string.sign_in_failed)
            } catch (e: Exception) {
                Log.w(TAG, "sign-in failed: ${e.javaClass.simpleName}")
                say(R.string.sign_in_failed)
            }
        }
    }

    /**
     * デバッグ版でエミュレータにつないでいるときだけ: Google の画面を通さずにサインインする。
     * Auth エミュレータは、署名のない JSON を Google の IDトークンとして受け付ける。
     */
    fun signInForEmulator(email: String) {
        if (!BuildConfig.USE_FIREBASE_EMULATORS) return
        viewModelScope.launch {
            try {
                val name = email.substringBefore("@")
                val fakeIdToken = JSONObject()
                    .put("sub", "emulator-" + name)
                    .put("email", email)
                    .put("email_verified", true)
                    .put("name", name)
                    .toString()
                signInWithGoogleIdToken(fakeIdToken)
            } catch (e: Exception) {
                Log.w(TAG, "emulator sign-in failed: ${e.javaClass.simpleName}")
                say(R.string.sign_in_failed)
            }
        }
    }

    private suspend fun signInWithGoogleIdToken(idToken: String) {
        graph.auth().signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
        _signedIn.value = true
        start()
    }

    private fun joined(familyId: String) {
        viewModelScope.launch {
            graph.store.update { it.copy(familyId = familyId, notMember = false, cursor = null, changedAt = null) }
            graph.sync.sync(forceFull = true)
            Widgets.updateAll(getApplication())
        }
    }

    fun createFamily(nickname: String) = runBusy { joined(graph.api.createFamily(nickname.trim())) }

    fun joinFamily(code: String, nickname: String) = runBusy { joined(graph.api.join(code.trim(), nickname.trim())) }

    private fun runBusy(block: suspend () -> Unit) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            try {
                block()
            } catch (e: Exception) {
                sayError(e)
            } finally {
                _busy.value = false
            }
        }
    }

    // ----- 一覧 -----

    /**
     * アプリを開いたウィジェット。一覧のタブをその対象に切り替えたら null に戻す（設計書5章）。
     * お知らせから開いたときは INVALID_APPWIDGET_ID で、対象の無いウィジェットと同じ「自分の担当」になる（設計書9章）
     */
    var openedFromWidget by mutableStateOf<Int?>(null)

    /** 手動更新（設計書4章）。定期更新と同じ取得処理をすぐに1回行う */
    fun refresh() = refresh(then = {})

    /** 履歴の更新ボタン（設計書4章）。一覧と同じ取得処理のあと、履歴も最新のものから読み直す */
    fun refreshHistory() {
        val pager = history
        refresh(then = { pager.refresh() })
    }

    private fun refresh(then: suspend () -> Unit) {
        if (_refreshing.value) return
        viewModelScope.launch {
            _refreshing.value = true
            when (graph.sync.sync()) {
                is SyncResult.Offline -> say(R.string.offline_cannot_refresh)
                is SyncResult.Failed -> say(R.string.refresh_failed)
                else -> try {
                    then()
                } catch (e: Exception) {
                    Log.w(TAG, "refresh failed: ${e.javaClass.simpleName}")
                    say(R.string.refresh_failed)
                }
            }
            Widgets.updateAll(getApplication())
            _refreshing.value = false
        }
    }

    /** TODO の操作。シートを閉じても途中で止まらないよう、アプリ全体のスコープで行う */
    private fun op(block: suspend () -> Unit) {
        graph.appScope.launch {
            try {
                block()
            } catch (e: Exception) {
                sayError(e)
            }
        }
    }

    fun add(input: NewTodo) = op { repo.addTodo(input) }

    /** 共有からの追加（設計書6章）。シートを閉じると共有元のアプリに戻り、一覧では確かめられないので、結果をトーストで出す */
    fun addShared(input: NewTodo) {
        graph.appScope.launch {
            val message = try {
                repo.addTodo(input)
                R.string.share_added
            } catch (e: Exception) {
                Log.w(TAG, "adding shared text failed: ${e.javaClass.simpleName}")
                R.string.save_failed
            }
            withContext(Dispatchers.Main) { Toast.makeText(getApplication(), message, Toast.LENGTH_SHORT).show() }
        }
    }

    fun edit(id: String, edit: TodoEdit) = op { repo.editTodo(id, edit) }
    fun editFromHistory(todo: TodoItem, edit: TodoEdit) = op { repo.editTodo(todo.id, edit, fromHistory = todo) }
    fun toggleDone(id: String) = op { repo.toggleDone(id) }
    fun toggleImportant(id: String) = op { repo.toggleImportant(id) }
    fun delete(id: String) = op { repo.deleteTodo(id) }
    fun move(id: String, prevId: String?, nextId: String?) = op { repo.moveTodo(id, prevId, nextId) }
    fun setSortMode(target: ViewTarget, mode: SortMode) = op { repo.setSortMode(target, mode) }

    // ----- 設定 -----

    fun addCategory(name: String) = op { repo.addCategory(name) }
    fun renameCategory(id: String, name: String) = op { repo.renameCategory(id, name) }
    fun moveCategory(id: String, delta: Int) = op { repo.moveCategory(id, delta) }
    fun changeNickname(name: String) = op { repo.changeNickname(name) }
    fun setGraceSeconds(seconds: Int) = op { repo.setGraceSeconds(seconds) }
    fun setWidgetTransparency(percent: Int) = op { repo.setWidgetTransparency(percent) }
    fun setRelativeDays(on: Boolean) = op { repo.setRelativeDays(on) }
    fun setDueNotice(on: Boolean, hour: Int) = op { repo.setDueNotice(on, hour) }
    fun setAssignedNotice(on: Boolean) = op { repo.setAssignedNotice(on) }
    fun setNoticePermissionAsked() = op { repo.setNoticePermissionAsked() }

    /** カテゴリの削除は Workers が行う（設計書12章）。途中で止まったものも同じ呼び出しで再開する */
    fun deleteCategory(id: String, moveTo: String) = runBusy {
        try {
            graph.api.deleteCategory(id, moveTo, graph.installationId())
            repo.forgetCategoryChanges(id)
        } finally {
            // 途中で失敗しても取り直し、「削除を再開」を出せるようにする
            graph.sync.sync()
            Widgets.updateAll(getApplication())
        }
    }

    fun issueInvite() = runBusy { _invite.value = graph.api.invite() }

    // ----- 履歴 -----

    var history by mutableStateOf(newHistoryPager())
        private set

    /** 履歴を開くたびに、最新のものから読み直す */
    fun openHistory() {
        history = newHistoryPager()
    }

    private fun newHistoryPager() = HistoryPager(viewModelScope, ::loadHistory, onUndone = { todo -> op { repo.undoneFromHistory(todo) } })

    /** 完了済を完了が新しい順に20件ずつ（設計書3章・13章）。削除済みは除くので、20件より少ないことがある */
    private suspend fun loadHistory(after: DocumentSnapshot?): Pair<List<TodoItem>, DocumentSnapshot?> {
        val familyId = graph.store.current().familyId ?: throw NotReadyException()
        var q = Refs.todos(graph.db(), familyId)
            .whereEqualTo(Field.DONE, true)
            .orderBy(Field.DONE_AT, Query.Direction.DESCENDING)
            .limit(HISTORY_PAGE.toLong())
        if (after != null) q = q.startAfter(after)
        val snap = q.get().await()
        val last = snap.documents.lastOrNull()?.takeIf { snap.size() == HISTORY_PAGE }
        return snap.documents.mapNotNull { it.toTodo() }.filter { !it.deleted } to last
    }

    companion object {
        private const val TAG = "AppViewModel"

        /** Workers のエラーコードと、利用者に出す文 */
        internal val ERROR_MESSAGES = mapOf(
            "offline" to R.string.error_offline,
            "not_allowed" to R.string.error_not_allowed,
            "invite_not_allowed" to R.string.error_invite_not_allowed,
            "already_member" to R.string.error_already_member,
            "invalid_code" to R.string.error_invalid_code,
            "code_used" to R.string.error_code_used,
            "code_expired" to R.string.error_code_expired,
            "not_member" to R.string.error_not_member,
            "worker_url_not_set" to R.string.error_worker_url,
        )
        const val HISTORY_PAGE = 20
    }
}

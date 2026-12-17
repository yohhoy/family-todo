package jp.yoh.android.familytodo

import android.app.Application
import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.installations.FirebaseInstallations
import jp.yoh.android.familytodo.data.LocalStore
import jp.yoh.android.familytodo.data.TodoRepository
import jp.yoh.android.familytodo.data.WorkersApi
import jp.yoh.android.familytodo.sync.SyncEngine
import jp.yoh.android.familytodo.sync.Work
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.tasks.await

/** アプリ全体で1つずつ使う部品 */
class AppGraph(context: Context) {
    val auth: () -> FirebaseAuth = { FirebaseAuth.getInstance() }
    val db: () -> FirebaseFirestore = { FirebaseFirestore.getInstance() }
    val store = LocalStore(context)
    val api = WorkersApi(BuildConfig.WORKER_BASE_URL, auth)
    val repo = TodoRepository(context, store, db)
    val sync = SyncEngine(store, db, auth)

    /**
     * 画面より長く生きる処理用。ウィジェットから開いたシートは閉じるとすぐ破棄されるので、
     * TODO の操作はここで最後まで行う。
     */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var cachedInstallationId: String? = null

    /** この端末の Firebase インストール ID。自分が送った通知を見分けるのに使う（設計書12章） */
    suspend fun installationId(): String? = cachedInstallationId ?: runCatching {
        FirebaseInstallations.getInstance().id.await()
    }.getOrNull()?.also { cachedInstallationId = it }
}

class FamilyTodoApp : Application() {
    val graph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        Work.schedulePeriodic(this)
    }
}

val Context.graph: AppGraph
    get() = (applicationContext as FamilyTodoApp).graph

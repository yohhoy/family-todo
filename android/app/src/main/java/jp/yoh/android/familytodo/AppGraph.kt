package jp.yoh.android.familytodo

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.annotation.VisibleForTesting
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.installations.FirebaseInstallations
import com.google.firebase.messaging.FirebaseMessaging
import java.time.LocalDate
import jp.yoh.android.familytodo.data.LocalStore
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.TodoRepository
import jp.yoh.android.familytodo.data.WorkersApi
import jp.yoh.android.familytodo.notice.DueReminder
import jp.yoh.android.familytodo.notice.Notifier
import jp.yoh.android.familytodo.sync.SyncEngine
import jp.yoh.android.familytodo.sync.Work
import jp.yoh.android.familytodo.widget.WidgetPreview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** アプリ全体で1つずつ使う部品 */
class AppGraph(private val context: Context) {
    val auth: () -> FirebaseAuth = { FirebaseAuth.getInstance() }
    val db: () -> FirebaseFirestore = { FirebaseFirestore.getInstance() }
    val store = LocalStore(context)
    val api = WorkersApi(BuildConfig.WORKER_BASE_URL, auth)
    val repo = TodoRepository(context, store, db)
    val sync = SyncEngine(
        store, db, auth,
        isOnline = { context.isOnline() },
        subscribe = { topic ->
            // FCM にはエミュレータが無く、登録が終わらないので行わない
            if (!BuildConfig.USE_FIREBASE_EMULATORS) FirebaseMessaging.getInstance().subscribeToTopic(topic).await()
        },
        onAssigned = ::showAssigned,
    )

    /**
     * 画面より長く生きる処理用。ウィジェットから開いたシートは閉じるとすぐ破棄されるので、
     * TODO の操作はここで最後まで行う。
     */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 担当のお知らせを出す（設計書9章）。設定でオフなら出さない */
    fun showAssigned(todos: List<TodoItem>) {
        appScope.launch {
            val settings = store.current().settings
            if (settings.assignedNotice) Notifier.showAssigned(context, todos, LocalDate.now(), settings.relativeDays)
        }
    }

    /** エミュレータ用の設定では ID を得られないので、テストではここに入れる */
    @Volatile
    @VisibleForTesting
    internal var cachedInstallationId: String? = null

    /** この端末の Firebase インストール ID。自分が送った通知を見分けるのに使う（設計書12章） */
    suspend fun installationId(): String? = cachedInstallationId ?: runCatching {
        FirebaseInstallations.getInstance().id.await()
    }.getOrNull()?.also { cachedInstallationId = it }
}

class FamilyTodoApp : Application() {
    val graph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.USE_FIREBASE_EMULATORS) useFirebaseEmulators()
        Work.schedulePeriodic(this)
        Notifier.createChannels(this)
        graph.appScope.launch { DueReminder.run(this@FamilyTodoApp) }
        graph.appScope.launch { WidgetPreview.register(this@FamilyTodoApp) }
    }

    /**
     * デバッグ版だけ: 手元の Firebase エミュレータにつなぐ。
     * 端末からは adb reverse で 127.0.0.1 の各ポートを PC へ流す（Android 17 はローカルネットワークを遮断するため）。
     */
    private fun useFirebaseEmulators() {
        // google-services.json があると、ここより先に本番のプロジェクトとして初期化されている。
        // そのままでは Worker と違うプロジェクトを読むので、ローカル専用（demo-）のプロジェクトで初期化し直す
        FirebaseApp.getApps(this).forEach { it.delete() }
        FirebaseApp.initializeApp(
            this,
            FirebaseOptions.Builder()
                .setProjectId(EMULATOR_PROJECT_ID)
                .setApplicationId("1:000000000000:android:0000000000000000")
                .setApiKey("emulator-api-key")
                .build(),
        )
        FirebaseAuth.getInstance().useEmulator(EMULATOR_HOST, 9099)
        FirebaseFirestore.getInstance().useEmulator(EMULATOR_HOST, 8080)
    }

    companion object {
        const val EMULATOR_HOST = "127.0.0.1"
        const val EMULATOR_PROJECT_ID = "demo-family-todo"
    }
}

val Context.graph: AppGraph
    get() = (applicationContext as FamilyTodoApp).graph

/** 通信できるネットワークがあるか。ないときは取得を始めずにオフラインとして扱う */
fun Context.isOnline(): Boolean {
    val cm = getSystemService(ConnectivityManager::class.java) ?: return true
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

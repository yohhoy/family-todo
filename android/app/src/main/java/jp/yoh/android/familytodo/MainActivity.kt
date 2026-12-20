package jp.yoh.android.familytodo

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.ui.AppViewModel
import jp.yoh.android.familytodo.ui.FamilyTodoTheme
import jp.yoh.android.familytodo.ui.HistoryScreen
import jp.yoh.android.familytodo.ui.LoginScreen
import jp.yoh.android.familytodo.ui.SettingsScreen
import jp.yoh.android.familytodo.ui.SetupScreen
import jp.yoh.android.familytodo.ui.TodoListScreen
import jp.yoh.android.familytodo.ui.ViewTargetSaver

private enum class Screen { LIST, HISTORY, SETTINGS }

/**
 * アプリの入口。最初に TODO 一覧画面を表示する（設計書3章）。
 * サインインしていなければログイン、家族のメンバーでなければ家族の作成・参加を出す。
 */
class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm.startOnce()
        // 回転などで作り直したときは、もう一度タブを切り替えない
        if (savedInstanceState == null) readWidget(intent)
        setContent {
            FamilyTodoTheme {
                Surface(Modifier.fillMaxSize()) { App(vm) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readWidget(intent)
    }

    /** ウィジェットから開いたなら、その対象のタブを出す（設計書5章） */
    private fun readWidget(intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id != AppWidgetManager.INVALID_APPWIDGET_ID) vm.openedFromWidget = id
    }
}

@androidx.compose.runtime.Composable
private fun App(vm: AppViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val signedIn by vm.signedIn.collectAsStateWithLifecycle()
    val resolving by vm.resolving.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val invite by vm.invite.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var screen by rememberSaveable { mutableStateOf(Screen.LIST) }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    // 履歴や設定を開いたままでも一覧に戻す。タブは TodoListScreen が切り替える
    val fromWidget = vm.openedFromWidget
    LaunchedEffect(fromWidget) { if (fromWidget != null) screen = Screen.LIST }

    val s = state
    when {
        s == null || (signedIn && resolving && s.familyId == null) ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        !signedIn -> LoginScreen(vm, snackbar)
        s.familyId == null || s.notMember -> SetupScreen(vm, s, busy, snackbar)
        else -> {
            // 一覧で選んだタブ。履歴や設定から戻っても保つよう、画面の切り替えの外で持つ
            var selected by rememberSaveable(stateSaver = ViewTargetSaver) { mutableStateOf(ViewTarget.DEFAULT) }
            BackHandler(enabled = screen != Screen.LIST) { screen = Screen.LIST }
            when (screen) {
                Screen.LIST -> TodoListScreen(
                    vm, s, refreshing, snackbar,
                    selected = selected,
                    onSelect = { selected = it },
                    onOpenHistory = {
                        vm.openHistory()
                        screen = Screen.HISTORY
                    },
                    onOpenSettings = { screen = Screen.SETTINGS },
                )
                Screen.HISTORY -> HistoryScreen(vm.history, s, refreshing, snackbar, onRefresh = vm::refreshHistory) { screen = Screen.LIST }
                Screen.SETTINGS -> SettingsScreen(vm, s, busy, invite, snackbar) { screen = Screen.LIST }
            }
        }
    }
}

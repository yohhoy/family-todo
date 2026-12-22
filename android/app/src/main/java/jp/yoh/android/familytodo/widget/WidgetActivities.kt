package jp.yoh.android.familytodo.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import java.time.LocalDate
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.ui.AddTodoSheet
import jp.yoh.android.familytodo.ui.AppViewModel
import jp.yoh.android.familytodo.ui.EditTodoSheet
import jp.yoh.android.familytodo.ui.FamilyTodoTheme
import jp.yoh.android.familytodo.ui.targetName
import kotlinx.coroutines.launch

/**
 * ウィジェットから開く追加・編集シート（設計書5章・15章）。編集シートは、お知らせ（設計書9章）からも開く。
 * Glance はウィジェット内にシートを出せないため、透明な背景の Activity としてホーム画面の上に重ねる。
 * exported="false" で、ウィジェットとお知らせの PendingIntent 経由でだけ開く。
 */
class WidgetSheetActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val todoId = intent.getStringExtra(Widgets.KEY_TODO_ID.name)
        val fromNotice = intent.getBooleanExtra(EXTRA_FROM_NOTICE, false)
        val appWidgetId = intent.getIntExtra(Widgets.KEY_APPWIDGET_ID.name, AppWidgetManager.INVALID_APPWIDGET_ID)
        setContent {
            FamilyTodoTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                val s = state ?: return@FamilyTodoTheme
                if (s.familyId == null) {
                    LaunchedEffect(Unit) { finish() }
                    return@FamilyTodoTheme
                }
                // お知らせのあとに完了か削除されていたら、シートの代わりに一覧を開く。
                // 決めるのは開いたときだけ（シートでの削除や、開いている間の家族の完了では一覧に移らない）
                val openList = rememberSaveable { fromNotice && s.todos[todoId]?.done != false }
                if (openList) {
                    LaunchedEffect(Unit) {
                        startActivity(MainActivity.mineIntent(this@WidgetSheetActivity))
                        finish()
                    }
                    return@FamilyTodoTheme
                }
                val today = LocalDate.now()
                if (todoId == null) {
                    AddTodoSheet(s, s.settings.widgetTarget(appWidgetId), today, onAdd = vm::add, onDismiss = ::finish)
                } else {
                    val todo = s.todos[todoId]
                    if (todo == null) {
                        // 家族の誰かが先に削除した
                        LaunchedEffect(Unit) { finish() }
                    } else {
                        EditTodoSheet(
                            s, todo, today,
                            onSave = { vm.edit(todo.id, it) },
                            onDelete = { vm.delete(todo.id) },
                            onDismiss = ::finish,
                        )
                    }
                }
            }
        }
    }

    companion object {
        /** 追加の初期値は、開いたウィジェットの表示対象に合わせる（設計書6章） */
        fun addParams(appWidgetId: Int): ActionParameters = actionParametersOf(Widgets.KEY_APPWIDGET_ID to appWidgetId)

        fun editParams(todoId: String): ActionParameters = actionParametersOf(Widgets.KEY_TODO_ID to todoId)

        private const val EXTRA_FROM_NOTICE = "fromNotice"

        /** お知らせから編集シートを開く。identifier で、TODO ごとに別の PendingIntent にする */
        fun noticeIntent(context: Context, todoId: String): Intent = Intent(context, WidgetSheetActivity::class.java)
            .setIdentifier(todoId)
            .putExtra(Widgets.KEY_TODO_ID.name, todoId)
            .putExtra(EXTRA_FROM_NOTICE, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
    }
}

/**
 * ウィジェットの表示対象の選択（設計書5章）。置くとき（設定用 Activity）と、見出しのタップの両方で開く。
 * 置くときはホームアプリに代わって OS が開くので、どちらの場合も公開しなくてよい（設計書15章）。
 */
class WidgetTargetActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val configuring = intent.action == AppWidgetManager.ACTION_APPWIDGET_CONFIGURE
        // 置くときは、選ばずに閉じたらウィジェットを置かない
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val store = graph.store
        setContent {
            FamilyTodoTheme {
                val state by store.state.collectAsStateWithLifecycle(initialValue = null)
                val s = state ?: return@FamilyTodoTheme
                AlertDialog(
                    onDismissRequest = ::finish,
                    title = { Text(stringResource(R.string.widget_choose_target)) },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            for (t in s.viewTargets) {
                                Text(
                                    targetName(this@WidgetTargetActivity, s, t),
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        lifecycleScope.launch {
                                            graph.repo.setWidgetTarget(appWidgetId, t)
                                            if (configuring) {
                                                setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
                                            }
                                            finish()
                                        }
                                    }.padding(vertical = 12.dp),
                                )
                            }
                        }
                    },
                    confirmButton = {},
                    dismissButton = { TextButton(onClick = ::finish) { Text(stringResource(R.string.cancel)) } },
                )
            }
        }
    }
}

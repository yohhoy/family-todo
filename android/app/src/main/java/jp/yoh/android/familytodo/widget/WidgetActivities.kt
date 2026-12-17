package jp.yoh.android.familytodo.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import java.time.LocalDate
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.graph
import jp.yoh.android.familytodo.ui.AddTodoSheet
import jp.yoh.android.familytodo.ui.AppViewModel
import jp.yoh.android.familytodo.ui.EditTodoSheet
import jp.yoh.android.familytodo.ui.FamilyTodoTheme
import kotlinx.coroutines.launch

/**
 * ウィジェットから開く追加・編集シート（設計書5章・15章）。
 * Glance はウィジェット内にシートを出せないため、透明な背景の Activity としてホーム画面の上に重ねる。
 * exported="false" で、ウィジェットの PendingIntent 経由でだけ開く。
 */
class WidgetSheetActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val todoId = intent.getStringExtraOrNull(EXTRA_TODO_ID)
        val categoryId = intent.getStringExtraOrNull(EXTRA_CATEGORY_ID)
        val assignee = intent.getStringExtraOrNull(EXTRA_ASSIGNEE)
        setContent {
            FamilyTodoTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                val s = state ?: return@FamilyTodoTheme
                if (s.familyId == null) {
                    LaunchedEffect(Unit) { finish() }
                    return@FamilyTodoTheme
                }
                val today = LocalDate.now()
                if (todoId == null) {
                    AddTodoSheet(s, categoryId, assignee, today, onAdd = vm::add, onDismiss = ::finish)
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
        private const val EXTRA_TODO_ID = "todoId"
        private const val EXTRA_CATEGORY_ID = "categoryId"
        private const val EXTRA_ASSIGNEE = "assignee"

        /** 追加の初期値は開いた場所に合わせる（設計書6章） */
        fun addParams(target: ViewTarget, uid: String?): ActionParameters = actionParametersOf(
            ActionParameters.Key<String>(EXTRA_CATEGORY_ID) to ((target as? ViewTarget.OfCategory)?.categoryId ?: ""),
            ActionParameters.Key<String>(EXTRA_ASSIGNEE) to (if (target == ViewTarget.Mine) uid ?: "" else ""),
        )

        fun editParams(todoId: String): ActionParameters =
            actionParametersOf(ActionParameters.Key<String>(EXTRA_TODO_ID) to todoId)
    }
}

/** Intent の空文字の extra は「指定なし」として扱う */
private fun Intent.getStringExtraOrNull(key: String): String? = getStringExtra(key)?.takeIf { it.isNotEmpty() }

/**
 * ウィジェットの表示対象の選択（設計書5章）。置くとき（設定用 Activity）と、見出しのタップの両方で開く。
 * 置くときはランチャーから開かれるため、manifest の activity-alias だけを公開する。選べるのは表示対象だけ。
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
                val options = listOf(ViewTarget.All, ViewTarget.Mine) + s.selectableCategories.map { ViewTarget.OfCategory(it.id) }
                AlertDialog(
                    onDismissRequest = ::finish,
                    title = { Text(stringResource(R.string.widget_choose_target)) },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            for (t in options) {
                                Text(
                                    Widgets.targetName(this@WidgetTargetActivity, s, t),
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

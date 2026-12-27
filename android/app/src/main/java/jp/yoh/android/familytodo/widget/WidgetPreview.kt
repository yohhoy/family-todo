package jp.yoh.android.familytodo.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.glance.appwidget.GlanceAppWidgetManager
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.Category
import jp.yoh.android.familytodo.data.DeviceSettings
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.ViewTarget

/** ウィジェットの選択画面に出す見本（設計書5章・15章） */
object WidgetPreview {
    private const val PREFS = "widget_preview"
    private const val KEY_REGISTERED_FOR = "registeredFor"

    /**
     * 見本を OS に登録する。アプリのプロセスが起動するたびに呼び、要るときだけ登録する。
     * 回数の制限で断られたら記録せず、次の起動でやり直す
     */
    suspend fun register(context: Context) = Widgets.logFailure("register widget preview") {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val installedAt = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        val registeredFor = if (prefs.contains(KEY_REGISTERED_FOR)) prefs.getLong(KEY_REGISTERED_FOR, 0) else null
        if (!needsWidgetPreview(registeredFor, installedAt, isRegistered(context))) return@logFailure
        val result = GlanceAppWidgetManager(context).setWidgetPreviews(TodoWidgetReceiver::class)
        if (result == GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS) {
            prefs.edit { putLong(KEY_REGISTERED_FOR, installedAt) }
        } else {
            Log.w("Widgets", "widget preview not registered: $result")
        }
    }

    private fun isRegistered(context: Context): Boolean {
        val provider = ComponentName(context, TodoWidgetReceiver::class.java)
        return AppWidgetManager.getInstance(context).getInstalledProvidersForPackage(context.packageName, null)
            .any { it.provider == provider && it.generatedPreviewCategories and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
    }
}

/**
 * 見本を登録するか。登録には OS の回数制限があるので、アプリを入れるか更新したあとの1回にする。
 * [registeredFor] は前に登録したときのアプリの更新時刻、[installedAt] は今の更新時刻。
 * 入れた直後に登録すると、OS の更新処理で消えることがあるので、OS に無ければ（[registered] が false）登録し直す
 */
internal fun needsWidgetPreview(registeredFor: Long?, installedAt: Long, registered: Boolean): Boolean =
    !registered || registeredFor != installedAt

/**
 * 見本の中身。家族の TODO を選択画面に出さないよう、固定の内容にする。
 * 登録したあとは描き直されないので、日がたつと古くなる期限日は付けない
 */
internal fun widgetPreviewState(context: Context): LocalState {
    val category = Category("preview", context.getString(R.string.widget_preview_category))
    val todos = listOf(R.string.widget_preview_todo_1, R.string.widget_preview_todo_2, R.string.widget_preview_todo_3)
        .mapIndexed { i, title ->
            TodoItem(id = "preview$i", categoryId = category.id, title = context.getString(title), important = i == 0, order = i.toDouble())
        }
    return LocalState(
        uid = "preview",
        familyId = "preview",
        categories = mapOf(category.id to category),
        todos = todos.associateBy { it.id },
        settings = DeviceSettings(widgetTargets = mapOf(AppWidgetManager.INVALID_APPWIDGET_ID to ViewTarget.OfCategory(category.id))),
    )
}

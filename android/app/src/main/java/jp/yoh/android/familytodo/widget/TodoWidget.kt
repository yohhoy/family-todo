package jp.yoh.android.familytodo.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import jp.yoh.android.familytodo.R

/**
 * ホーム画面ウィジェット（設計書5章）。
 * いまは見出しだけの雛形。表示対象の選択・一覧・完了/重要の切り替え・＋・更新はこれから実装する。
 * データは DataStore から読み、Firestore には直接アクセスしない（設計書11章）。
 */
class TodoWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val title = context.getString(R.string.widget_target_all)
        provideContent {
            GlanceTheme {
                Content(title)
            }
        }
    }

    @Composable
    private fun Content(title: String) {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(GlanceTheme.colors.widgetBackground)
                .padding(12),
        ) {
            Text(text = title, style = TextStyle(color = GlanceTheme.colors.onSurface))
        }
    }
}

class TodoWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodoWidget()
}

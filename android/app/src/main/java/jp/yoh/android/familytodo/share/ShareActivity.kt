package jp.yoh.android.familytodo.share

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import jp.yoh.android.familytodo.MainActivity
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.parseSharedText
import jp.yoh.android.familytodo.ui.AddTodoSheet
import jp.yoh.android.familytodo.ui.AppViewModel
import jp.yoh.android.familytodo.ui.FamilyTodoTheme

/**
 * 他のアプリの共有メニューから開く追加シート（設計書6章）。共有元のアプリの上に重ねる。
 * 他のアプリに公開するので、件名と本文の文字だけを受け取り、「追加」を押すまで何も登録しない（設計書15章）。
 */
class ShareActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action != Intent.ACTION_SEND) {
            finish()
            return
        }
        // 装飾付きの文字列で渡すアプリもあるので、String に限らず受け取る
        val shared = parseSharedText(
            subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString(),
            text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
        )
        setContent {
            FamilyTodoTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                val signedIn by vm.signedIn.collectAsStateWithLifecycle()
                val s = state ?: return@FamilyTodoTheme
                if (!signedIn || s.familyId == null || s.notMember) {
                    LaunchedEffect(Unit) {
                        Toast.makeText(applicationContext, R.string.share_needs_family, Toast.LENGTH_LONG).show()
                        startActivity(Intent(this@ShareActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        finish()
                    }
                    return@FamilyTodoTheme
                }
                AddTodoSheet(s, target = null, LocalDate.now(), onAdd = vm::addShared, onDismiss = ::finish, shared = shared)
            }
        }
    }
}

package jp.yoh.android.familytodo.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.limit

// ログイン、家族の作成と参加（設計書3章）

@Composable
fun LoginScreen(vm: AppViewModel, snackbar: SnackbarHostState) {
    val activity = LocalActivity.current ?: return
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.sign_in_lead), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(24.dp))
            Button(onClick = { vm.signIn(activity) }) { Text(stringResource(R.string.sign_in_google)) }
            if (BuildConfig.USE_FIREBASE_EMULATORS) {
                // デバッグ版でエミュレータにつないでいるときだけ出す
                var email by rememberSaveable { mutableStateOf("parent@example.com") }
                Spacer(Modifier.height(32.dp))
                OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("エミュレータ用アカウント") }, singleLine = true)
                OutlinedButton(onClick = { vm.signInForEmulator(email.trim()) }) { Text("エミュレータでサインイン") }
            }
        }
    }
}

/** 家族の作成・参加（設計書3章）。ニックネームの初期値は Google アカウントの名前 */
@Composable
fun SetupScreen(vm: AppViewModel, state: LocalState, busy: Boolean, snackbar: SnackbarHostState) {
    var nickname by rememberSaveable { mutableStateOf((vm.googleDisplayName ?: "").limit(Limits.NICKNAME)) }
    var code by rememberSaveable { mutableStateOf("") }
    val nickOk = nickname.isNotBlank()
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineSmall)
            if (state.notMember) Text(stringResource(R.string.setup_not_member), color = MaterialTheme.colorScheme.error)
            NicknameField(nickname, stringResource(R.string.setup_nickname), Modifier.fillMaxWidth()) { nickname = it }
            Button(onClick = { vm.createFamily(nickname) }, enabled = nickOk && !busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.setup_create))
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text(stringResource(R.string.setup_join_lead), style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.uppercase().take(12) },
                label = { Text(stringResource(R.string.setup_code)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                colors = hintColors(code),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = { vm.joinFamily(code, nickname) },
                enabled = nickOk && code.isNotBlank() && !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.setup_join)) }
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

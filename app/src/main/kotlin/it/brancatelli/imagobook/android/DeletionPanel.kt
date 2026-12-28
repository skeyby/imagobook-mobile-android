package it.brancatelli.imagobook.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import android.os.SystemClock
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.delay

internal class DeletionPanel(private val host: String) : ActionPanel(R.string.delete_account) {
    private var challenge by mutableStateOf<DeletionChallenge?>(null)
    private var deleting = false

    override fun failed(e: Exception, model: ImagoModel) {
        status = (e as? Failure)?.status
        if (status != 422 && status != 429) challenge = null
        error = when {
            e is DeletionUnsupported -> {
                model.deletionUnavailable = true
                R.string.unsupported
            }
            e is CodeExpired -> R.string.code_expired
            e is LastAdministrator -> R.string.last_admin
            status == 409 -> R.string.delete_conflict
            status == 422 -> R.string.code_invalid
            status == 429 -> R.string.rate_limited
            status == 403 -> R.string.forbidden
            e is WriteUnconfirmed && deleting -> {
                model.deletionUncertain = true
                R.string.delete_uncertain
            }
            deleting -> R.string.request_failed
            else -> R.string.code_failed
        }
    }

    @Composable override fun Content(model: ImagoModel) {
        Text(stringResource(R.string.delete_warning, host))
        if (model.deletionUncertain || model.deletionUnavailable) return
        val current = challenge
        if (current == null) {
            OutlinedButton(enabled = !busy, onClick = {
                deleting = false
                model.perform(this, { auth ->
                    DeletionChallenge.request(this, auth, System.currentTimeMillis(), SystemClock::elapsedRealtime)
                }, renewEarly = true) { challenge = it }
            }) { Text(stringResource(R.string.request_code)) }
            return
        }
        var code by remember(current) { mutableStateOf("") }
        var confirm by remember(current) { mutableStateOf(false) }
        var seconds by remember(current) { mutableLongStateOf((current.remaining() + 999) / 1000) }
        LaunchedEffect(current, busy) {
            while (!busy) {
                seconds = (current.remaining() + 999) / 1000
                if (seconds == 0L) {
                    failed(CodeExpired(), model)
                    break
                }
                delay(500)
            }
        }
        Text(stringResource(R.string.code_until, seconds / 60, seconds % 60))
        OutlinedTextField(code, { if (it.length <= 8 && it.all { c -> c in '0'..'9' }) code = it },
            label = { Text(stringResource(R.string.delete_code)) }, singleLine = true, enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            visualTransformation = PasswordVisualTransformation())
        Button(enabled = validDeletionCode(code) && !busy && seconds > 0, onClick = { confirm = true },
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
            Text(stringResource(R.string.delete_account))
        }
        if (confirm) AlertDialog(onDismissRequest = { confirm = false },
            title = { Text(host) }, text = { Text(stringResource(R.string.delete_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    deleting = true
                    model.confirmDeletion(this, current, code)
                    code = ""
                }) { Text(stringResource(R.string.delete_final), color = MaterialTheme.colorScheme.error) }
            }, dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel_post)) }
            })
    }
}

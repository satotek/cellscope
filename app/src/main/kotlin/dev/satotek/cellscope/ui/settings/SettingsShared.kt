package dev.satotek.cellscope.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.sp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TextSettingDialog(
    title: String,
    initial: String,
    placeholder: String,
    allowEmpty: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    val trimmed = draft.trim()
    val valid = allowEmpty || trimmed.isNotEmpty()
    val submit = {
        if (valid) {
            onConfirm(trimmed)
            onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                placeholder = { Text(placeholder, fontFamily = Numeric, fontSize = 13.sp, color = Palette.textDim) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = submit, enabled = valid, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ConfirmDialog(kind: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val (title, body, action) = when (kind) {
        "install" -> Triple(stringResource(R.string.confirm_install_title), stringResource(R.string.confirm_install_body), stringResource(R.string.privapp_enable))
        "remove" -> Triple(stringResource(R.string.confirm_remove_title), stringResource(R.string.confirm_remove_body), stringResource(R.string.privapp_remove))
        "clear" -> Triple(stringResource(R.string.clear_history), stringResource(R.string.confirm_clear_body), stringResource(R.string.clear))
        else -> Triple(stringResource(R.string.privapp_reboot), stringResource(R.string.confirm_reboot_body), stringResource(R.string.privapp_reboot))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            Button(onClick = {
                onConfirm()
                onDismiss()
            }, shapes = ButtonDefaults.shapes()) { Text(action) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

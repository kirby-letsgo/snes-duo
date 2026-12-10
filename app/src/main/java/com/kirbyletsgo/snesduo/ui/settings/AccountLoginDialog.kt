package com.kirbyletsgo.snesduo.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.kirbyletsgo.snesduo.ui.ControllerDialog
import com.kirbyletsgo.snesduo.ui.DialogButton

/** Log in needs both fields filled in (and no check under way). */
internal fun canLogIn(name: String, password: String, busy: Boolean): Boolean =
    !busy && name.isNotBlank() && password.isNotBlank()

/**
 * A user name and password dialog for an online account. The user name field has focus first; Log in stays disabled
 * until both fields are filled in. The password is never kept in saved instance state.
 */
@Composable
fun AccountLoginDialog(
    title: String,
    busy: Boolean,
    error: String?,
    onLogIn: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val nameFocus = remember { FocusRequester() }
    val ready = canLogIn(name, password, busy)
    ControllerDialog(
        title = title,
        confirm = DialogButton(if (busy) "Checking…" else "Log in", enabled = ready) {
            if (ready) onLogIn(name.trim(), password)
        },
        dismiss = DialogButton("Cancel", onDismiss),
        onDismiss = onDismiss,
        initialFocus = nameFocus
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                name,
                { name = it },
                label = { Text("User name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().focusRequester(nameFocus)
            )
            OutlinedTextField(
                password,
                { password = it },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

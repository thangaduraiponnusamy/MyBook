package com.mybook.app.ui.auth

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mybook.app.AppContainer
import com.mybook.app.R
import com.mybook.app.data.Session
import com.mybook.app.ui.common.ActionViewModel
import com.mybook.app.ui.common.appViewModel

class AuthViewModel(container: AppContainer) : ActionViewModel() {
    private val auth = container.auth
    val session = auth.session

    fun signIn(login: String, password: String) = action { auth.signIn(login, password) }

    fun changePassword(current: String, next: String, confirm: String, onSuccess: () -> Unit = {}) = action {
        require(next == confirm) { "New passwords do not match" }
        auth.changePassword(current, next)
        onSuccess()
    }

    fun signOut() = auth.signOut()
}

/** Shows sign-in (and the first-login password change) until a login is ready, then [content]. */
@Composable
fun AuthGate(content: @Composable () -> Unit) {
    val vm = appViewModel { AuthViewModel(it) }
    val session by vm.session.collectAsStateWithLifecycle()
    when (val s = session) {
        Session.NotConfigured -> Centered(
            "Firebase is not set up",
            "This app build has no Firebase settings. Build it with FIREBASE_API_KEY, FIREBASE_APP_ID and " +
                "FIREBASE_PROJECT_ID (see README).",
        ) {}
        Session.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is Session.SignedOut -> LoginScreen(vm, s.message)
        is Session.Ready -> if (s.profile.mustChangePassword) ChangePasswordScreen(vm, forced = true) else content()
    }
}

@Composable
private fun Centered(title: String, text: String?, body: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.ic_logo), contentDescription = null, modifier = Modifier.size(88.dp))
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (text != null) {
            Spacer(Modifier.height(8.dp))
            Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(24.dp))
        body()
    }
}

@Composable
private fun LoginScreen(vm: AuthViewModel, sessionMessage: String?) {
    var login by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    Centered("Sign in to MyBook", "Use your email or mobile number. The master login is admin2.") {
        OutlinedTextField(
            value = login,
            onValueChange = { login = it.take(80) },
            label = { Text("Email or mobile number") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth().testTag("login"),
        )
        Spacer(Modifier.height(12.dp))
        PasswordField("Password", password, "password") { password = it }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = { vm.signIn(login, password) },
            enabled = !vm.busy,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().testTag("signIn"),
        ) {
            Text(if (vm.busy) "Signing in…" else "Sign in", modifier = Modifier.padding(vertical = 6.dp), fontWeight = FontWeight.Bold)
        }
        ErrorText(vm.message ?: sessionMessage)
        Spacer(Modifier.height(12.dp))
        Text(
            "No account? Ask the master (admin2) or a book admin to add you.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** First login (forced) or from the account menu. */
@Composable
fun ChangePasswordScreen(vm: AuthViewModel, forced: Boolean, onDone: () -> Unit = {}) {
    var current by rememberSaveable { mutableStateOf("") }
    var next by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf("") }
    Centered(
        "Change password",
        if (forced) "Please choose your own password before you continue (at least 8 characters)." else "At least 8 characters.",
    ) {
        PasswordField("Current password", current, "current") { current = it }
        Spacer(Modifier.height(12.dp))
        PasswordField("New password", next, "newPassword") { next = it }
        Spacer(Modifier.height(12.dp))
        PasswordField("Repeat new password", confirm, "confirmPassword") { confirm = it }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = { vm.changePassword(current, next, confirm, onDone) },
            enabled = !vm.busy,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().testTag("savePassword"),
        ) {
            Text("Save password", modifier = Modifier.padding(vertical = 6.dp), fontWeight = FontWeight.Bold)
        }
        ErrorText(vm.message)
        Spacer(Modifier.height(8.dp))
        if (forced) {
            TextButton(onClick = vm::signOut, modifier = Modifier.fillMaxWidth()) { Text("Sign out") }
        } else {
            TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Back") }
        }
    }
}

@Composable
private fun PasswordField(label: String, value: String, tag: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.take(128)) },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

@Composable
private fun ErrorText(text: String?) {
    if (text == null) return
    Spacer(Modifier.height(12.dp))
    Text(text, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
}

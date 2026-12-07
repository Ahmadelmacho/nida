package com.ahmadelmacho.nida.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ahmadelmacho.nida.core.SyncConnectionStatus
import com.ahmadelmacho.nida.core.SyncStateUi
import com.ahmadelmacho.nida.model.NidaController
import com.ahmadelmacho.nida.ui.theme.LocalNidaPalette

private fun launchAuthBrowser(context: Context, uri: Uri) {
    val opened = runCatching {
        val customTabs = CustomTabsIntent.Builder().setShowTitle(true).build()
        customTabs.launchUrl(context, uri)
    }.isSuccess
    if (!opened) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

private fun syncStatusText(status: SyncConnectionStatus, pendingCount: Int): String = when (status) {
    SyncConnectionStatus.LIVE ->
        if (pendingCount > 0) "Syncing $pendingCount change${if (pendingCount == 1) "" else "s"}…" else "Live · synced"
    SyncConnectionStatus.SYNCING -> "Syncing…"
    SyncConnectionStatus.CONNECTING -> "Connecting…"
    SyncConnectionStatus.OFFLINE ->
        if (pendingCount > 0) "Offline · $pendingCount queued" else "Offline · saved locally"
    SyncConnectionStatus.ERROR -> "Sync paused"
    SyncConnectionStatus.SIGNED_OUT -> "Not signed in"
}

private fun initials(name: String?, email: String): String {
    val source = name?.trim()?.takeIf { it.isNotEmpty() } ?: email.trim()
    val parts = source.split(Regex("[\\s@._-]+")).filter { it.isNotEmpty() }
    return when {
        parts.size >= 2 -> "${parts[0][0]}${parts[1][0]}".uppercase()
        source.length >= 2 -> source.take(2).uppercase()
        source.isNotEmpty() -> source.uppercase()
        else -> "N"
    }
}

@Composable
fun AccountSyncCard(
    syncState: SyncStateUi,
    controller: NidaController,
    onSignedIn: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalNidaPalette.current
    val context = LocalContext.current

    var email by rememberSaveable { mutableStateOf(syncState.rememberedAccount?.email.orEmpty()) }
    var code by rememberSaveable { mutableStateOf("") }
    var awaitingCode by rememberSaveable { mutableStateOf(false) }
    var devCodeHint by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(syncState.rememberedAccount?.email) {
        val remembered = syncState.rememberedAccount?.email
        if (!syncState.signedIn && email.isBlank() && !remembered.isNullOrBlank()) {
            email = remembered
        }
    }

    LaunchedEffect(syncState.signedIn) {
        if (syncState.signedIn) {
            awaitingCode = false
            code = ""
            devCodeHint = null
            localError = null
            confirmDelete = false
            onSignedIn?.invoke()
        }
    }

    fun sendCode(targetEmail: String) {
        val trimmed = targetEmail.trim()
        if (trimmed.isEmpty()) {
            localError = "Enter your email address."
            return
        }
        busy = true
        localError = null
        devCodeHint = null
        controller.startEmailSignIn(trimmed) { result ->
            busy = false
            result
                .onSuccess { res ->
                    email = trimmed
                    code = ""
                    awaitingCode = true
                    devCodeHint = res.devCode
                }
                .onFailure { err ->
                    localError = err.message ?: "Could not send your 6-digit code."
                }
        }
    }

    fun verifyCode() {
        val digits = code.filter { it.isDigit() }
        if (digits.length != 6) {
            localError = "Enter all 6 digits from your email."
            return
        }
        busy = true
        localError = null
        controller.verifyEmailSignIn(email, digits) { result ->
            busy = false
            result.onFailure { err ->
                localError = err.message ?: "Could not verify that code."
            }
        }
    }

    fun startGoogle() {
        localError = null
        val uri = controller.prepareGoogleSignInUri()
        launchAuthBrowser(context, uri)
    }

    val shownError = localError ?: syncState.error

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!shownError.isNullOrBlank()) {
                Text(
                    text = shownError,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.missed
                )
            }

            if (syncState.signedIn && syncState.user != null) {
                val user = syncState.user
                val dotColor = when (syncState.status) {
                    SyncConnectionStatus.LIVE -> palette.onTime
                    SyncConnectionStatus.CONNECTING, SyncConnectionStatus.SYNCING -> palette.accent
                    else -> palette.missed
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(palette.accentSoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = initials(user.name, user.email),
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.accent,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = user.name?.takeIf { it.isNotBlank() } ?: user.email,
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!user.name.isNullOrBlank()) {
                            Text(
                                text = user.email,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.ink2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Text(
                                text = syncStatusText(syncState.status, syncState.pendingCount),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.ink2
                            )
                        }
                    }
                }

                Text(
                    text = "Synced in real time: prayer tracker, location, calculation method, prayer rules, voices, theme, and time format.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { controller.syncNow() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.bg
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        Text("Sync now", style = MaterialTheme.typography.labelLarge)
                    }
                    OutlinedButton(
                        onClick = { controller.signOut() },
                        border = BorderStroke(1.dp, palette.border),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        Text("Sign out", style = MaterialTheme.typography.labelLarge, color = palette.ink)
                    }
                }

                Text(
                    text = "Signing out keeps local data intact and remembers your email here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink3
                )

                HorizontalDivider(color = palette.border)

                if (confirmDelete) {
                    Text(
                        text = "Permanently delete your cloud account and synced prayers?",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.missed
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                confirmDelete = false
                                email = ""
                                code = ""
                                awaitingCode = false
                                controller.deleteSyncAccount()
                            },
                            border = BorderStroke(1.dp, palette.missed),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Yes, delete", color = palette.missed)
                        }
                        TextButton(onClick = { confirmDelete = false }) {
                            Text("Cancel", color = palette.ink2)
                        }
                    }
                } else {
                    TextButton(
                        onClick = { confirmDelete = true },
                        modifier = Modifier.padding(0.dp)
                    ) {
                        Text(
                            text = "Delete cloud account and synced data",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink3
                        )
                    }
                }
            } else {
                Text(
                    text = "Sync tracked prayers and preferences in real time across your devices. Always free.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2
                )

                val remembered = syncState.rememberedAccount
                if (remembered != null && !awaitingCode) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.surfaceRaised,
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Last signed in with ${if (remembered.provider == "google") "Google" else "email"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.ink3
                            )
                            Text(
                                text = remembered.email,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.ink,
                                fontWeight = FontWeight.Medium
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        if (remembered.provider == "google") {
                                            startGoogle()
                                        } else {
                                            sendCode(remembered.email)
                                        }
                                    },
                                    enabled = !busy,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.accent,
                                        contentColor = palette.bg
                                    ),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("Continue", style = MaterialTheme.typography.labelMedium)
                                }
                                TextButton(
                                    onClick = {
                                        controller.forgetRememberedAccount()
                                        email = ""
                                    },
                                    enabled = !busy
                                ) {
                                    Text("Forget", color = palette.ink2)
                                }
                            }
                        }
                    }
                }

                if (syncState.googleAuthPending) {
                    Text(
                        text = "Finish Google sign-in in your browser. Nida will reconnect automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.ink2
                    )
                    OutlinedButton(
                        onClick = { controller.cancelGoogleSignIn() },
                        border = BorderStroke(1.dp, palette.border),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Cancel Google sign-in", color = palette.ink)
                    }
                } else {
                    OutlinedButton(
                        onClick = { startGoogle() },
                        enabled = !busy,
                        border = BorderStroke(1.dp, palette.border),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        Text(
                            text = "Continue with Google",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.ink
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(modifier = Modifier.weight(1f), color = palette.border)
                    Text(
                        text = "or 6-digit email code",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.ink3
                    )
                    HorizontalDivider(modifier = Modifier.weight(1f), color = palette.border)
                }

                if (!awaitingCode) {
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("Email address") },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { sendCode(email) },
                        enabled = !busy && email.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.bg
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        Text(
                            text = if (busy) "Sending code…" else "Send 6-digit code",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                } else {
                    Text(
                        text = "Enter the 6-digit code sent to $email.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.ink2
                    )
                    if (!devCodeHint.isNullOrBlank()) {
                        Text(
                            text = "Dev mode code: $devCodeHint",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.accent
                        )
                    }
                    OutlinedTextField(
                        value = code,
                        onValueChange = { next -> code = next.filter { it.isDigit() }.take(6) },
                        label = { Text("6-digit code") },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = MaterialTheme.typography.titleMedium.copy(
                            letterSpacing = 6.sp,
                            textAlign = TextAlign.Center
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { verifyCode() },
                        enabled = !busy && code.length == 6,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.bg
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        Text(
                            text = if (busy) "Verifying…" else "Verify and sign in",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = { sendCode(email) }, enabled = !busy) {
                            Text("Resend code", color = palette.accent)
                        }
                        TextButton(
                            onClick = {
                                awaitingCode = false
                                code = ""
                                localError = null
                            },
                            enabled = !busy
                        ) {
                            Text("Change email", color = palette.ink2)
                        }
                    }
                }
            }
        }
    }
}

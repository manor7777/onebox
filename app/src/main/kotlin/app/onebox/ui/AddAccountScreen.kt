package app.onebox.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.Account
import app.onebox.data.Provider
import app.onebox.data.Providers
import app.onebox.data.TextUtil
import app.onebox.mail.Mail
import app.onebox.push.Push
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Add an account with an app password. The provider is picked from the address (Gmail, iCloud, Yahoo, ...), and its
 * step-by-step guide for making an app password on an Android phone is shown right here, with a button that opens the
 * provider's app-password page in the browser.
 */
@Composable
fun AddAccountScreen(onDone: () -> Unit) {
    val hz = remember { HazeState() }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts by Mail.accounts.collectAsStateWithLifecycle()
    var email by remember { mutableStateOf("") }
    var nickname by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var providerId by remember { mutableStateOf<String?>(null) } // null = follow the address
    val provider: Provider = providerId?.let(Providers::byId) ?: Providers.detect(email)
    var advanced by remember { mutableStateOf(false) }
    var imapHost by remember { mutableStateOf("") }
    var imapPort by remember { mutableStateOf("993") }
    var smtpHost by remember { mutableStateOf("") }
    var smtpPort by remember { mutableStateOf("465") }
    var smtpSsl by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // Fill the server fields from the preset (or guesses for "Other") until the user edits them.
    LaunchedEffect(provider.id, email) {
        if (provider.id != "other") {
            imapHost = provider.imapHost; imapPort = provider.imapPort.toString()
            smtpHost = provider.smtpHost; smtpPort = provider.smtpPort.toString(); smtpSsl = provider.smtpSsl
        } else if (!advanced) {
            val (i, s) = Providers.guessHosts(email)
            imapHost = i; smtpHost = s; imapPort = "993"; smtpPort = "465"; smtpSsl = true
        }
    }
    val showServers = provider.id == "other" || advanced

    fun add() {
        val e = email.trim()
        if (!TextUtil.looksLikeEmail(e)) { error = "Enter your full email address."; return }
        if (password.isBlank()) { error = "Paste the app password."; return }
        if (imapHost.isBlank() || smtpHost.isBlank()) { error = "Enter the IMAP and SMTP servers."; advanced = true; return }
        if (accounts.any { it.email.equals(e, true) }) { error = "That account is already added."; return }
        val a = Account(
            id = UUID.randomUUID().toString(), email = e, name = name.trim(), nickname = nickname.trim(),
            imapHost = imapHost.trim(), imapPort = imapPort.toIntOrNull() ?: 993, imapSsl = (imapPort.toIntOrNull() ?: 993) != 143,
            smtpHost = smtpHost.trim(), smtpPort = smtpPort.toIntOrNull() ?: 465, smtpSsl = smtpSsl,
            color = Account.nextColor(accounts.map { it.color }),
        )
        busy = true; error = null
        scope.launch {
            // App passwords are often shown in groups ("abcd efgh ijkl mnop"): the spaces aren't part of it.
            val pw = if (provider.id == "gmail") password.replace(" ", "") else password.trim()
            val err = Mail.addAccount(a, pw)
            busy = false
            if (err != null) error = err
            else {
                Push.ensure(ctx)
                Mail.scope.launch { Mail.refreshAll() }
                onDone()
            }
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        GlassHeaderPage(
            hz,
            header = {
                PageHeaderRow(
                    "Add account", Modifier.padding(horizontal = 12.dp),
                    leading = { GlassIconButton(hz, Icons.AutoMirrored.Outlined.ArrowBack, "Back", Modifier.padding(end = 12.dp), onClick = onDone) },
                )
            },
        ) { headerH ->
            Column(
                Modifier.fillMaxSize().haze(hz).verticalScroll(rememberScrollState())
                    .padding(top = headerH + 8.dp, start = 16.dp, end = 16.dp).imePadding().navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Field(email, { email = it; error = null }, "Email address", KeyboardType.Email)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Providers.all.forEach { p -> GlassChip(hz, p.id == provider.id, p.label) { providerId = p.id } }
                }
                Guide(provider, onOpen = { url -> runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } })
                Field(
                    password, { password = it; error = null }, "App password", KeyboardType.Password,
                    visual = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    trailing = {
                        IconButton(onClick = { show = !show }) {
                            Icon(if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (show) "Hide" else "Show")
                        }
                    },
                    supporting = "Stored encrypted on this phone only.",
                )
                Field(nickname, { nickname = it }, "Nickname (optional)", KeyboardType.Text, capitalize = true,
                    supporting = "Shown on this account's mail in the unified inbox, e.g. Work or Personal.")
                Field(name, { name = it }, "Your name for sent mail (optional)", KeyboardType.Text, capitalize = true)
                if (provider.id != "other") TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide server settings" else "Server settings") }
                if (showServers) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { Field(imapHost, { imapHost = it }, "IMAP server", KeyboardType.Uri) }
                        Box(Modifier.width(96.dp)) { Field(imapPort, { imapPort = it.filter(Char::isDigit) }, "Port", KeyboardType.Number) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { Field(smtpHost, { smtpHost = it }, "SMTP server", KeyboardType.Uri) }
                        Box(Modifier.width(96.dp)) {
                            Field(smtpPort, { v -> smtpPort = v.filter(Char::isDigit); smtpSsl = smtpPort != "587" }, "Port", KeyboardType.Number)
                        }
                    }
                    Text(
                        "IMAP 993 = SSL/TLS, 143 = STARTTLS. SMTP 465 = SSL/TLS, 587 = STARTTLS.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    GlassPillButton(hz, null, if (busy) "Checking…" else "Add account", enabled = !busy) { add() }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

/** The provider's numbered steps for making an app password on Android. */
@Composable
private fun Guide(p: Provider, onOpen: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Key, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                if (p.id == "other") "Your mail server" else "Make a ${p.label} app password",
                Modifier.padding(start = 8.dp), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall,
            )
        }
        if (p.id != "other") Text(
            "Onebox can't use \"Sign in with ${if (p.id == "gmail") "Google" else p.label}\", so it signs in with an app password: a separate password just for this app, which you can revoke at any time.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        p.warning?.let {
            Row(
                Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.errorContainer).padding(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(Icons.Outlined.WarningAmber, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onErrorContainer)
                Text(it, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
        p.steps.forEachIndexed { i, s ->
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
                Text(s, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        p.appPasswordUrl?.let { url ->
            FilledTonalButton(onClick = { onOpen(url) }, shape = CircleShape) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
                Text("Open the app passwords page", Modifier.padding(start = 8.dp))
            }
        }
    }
}

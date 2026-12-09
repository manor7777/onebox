package app.onebox.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.Account
import app.onebox.data.PushStatus
import app.onebox.mail.Mail
import app.onebox.push.Push
import app.onebox.update.UpdateChecker
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(onBack: () -> Unit, onAddAccount: () -> Unit) {
    val hz = remember { HazeState() }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts by Mail.accounts.collectAsStateWithLifecycle()
    val status by Mail.status.collectAsStateWithLifecycle()
    val push by Mail.prefs.push.collectAsStateWithLifecycle()
    val theme by Mail.prefs.theme.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<Account?>(null) }
    var confirmImages by remember { mutableStateOf(false) }
    // Re-read system state when coming back from Android's settings.
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val notifOk = remember(tick) { ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED }
    val batteryOk = remember(tick) { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }
    val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val versionCode = remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode }
    val versionName = remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }
    var update by remember { mutableStateOf<UpdateChecker.Result?>(null) }
    var checking by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        GlassHeaderPage(
            hz,
            header = {
                PageHeaderRow(
                    "Settings", Modifier.padding(horizontal = 12.dp),
                    leading = { GlassIconButton(hz, Icons.AutoMirrored.Outlined.ArrowBack, "Back", Modifier.padding(end = 12.dp), onClick = onBack) },
                )
            },
        ) { headerH ->
            Column(
                Modifier.fillMaxSize().haze(hz).glassBackdrop().verticalScroll(rememberScrollState())
                    .padding(top = headerH + ScrimFade + 6.dp, start = 16.dp, end = 16.dp).navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Section("Accounts") {
                    if (accounts.isEmpty()) Text("No accounts yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    accounts.forEach { a ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(Color(a.color)))
                            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                Text(a.tag, fontWeight = FontWeight.SemiBold)
                                Text(a.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    statusText(status[a.id], push), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    color = if (status[a.id] is PushStatus.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            GlassSmallButton("Remove", color = MaterialTheme.colorScheme.error) { removing = a }
                        }
                    }
                    GlassPillButton(hz, Icons.Outlined.PersonAdd, "Add account", onClick = onAddAccount)
                }

                Section("Instant mail") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Push (IMAP IDLE)", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Keeps a connection open to each mail server, so new mail arrives in seconds instead of every 15 minutes. " +
                                    "Android requires a notification while it runs, so Onebox keeps it as quiet as possible (no sound, no status bar icon). You can hide it completely below. " +
                                    "Off: Onebox checks about every 15 minutes.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        GlassSwitch(push, Modifier.padding(start = 12.dp)) { Mail.prefs.setPush(it); Push.ensure(ctx) }
                    }
                    GlassPillButton(hz, null, "Hide the \"Instant mail\" notification") {
                        // The push service keeps running with the channel off; Android just stops showing the notification.
                        ctx.startActivity(
                            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, app.onebox.push.Notifier.CH_PUSH),
                        )
                    }
                    Text(
                        "Opens the \"Push service\" notification settings: turn it off and the notification disappears while instant mail keeps working. " +
                            "(It can still be seen under Android's active apps list.)",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    CheckRow(
                        ok = batteryOk, title = "Battery: Unrestricted",
                        okText = "Android won't put the push connection to sleep.",
                        fixText = "Recommended. Without it Android may pause the connection when the phone is idle and mail arrives late. Tap, then Battery (or App battery usage) → Unrestricted.",
                    ) {
                        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                    }
                    CheckRow(
                        ok = notifOk, title = "Notifications",
                        okText = "New mail is notified.", fixText = "Off: Onebox can't tell you about new mail. Tap to allow.",
                    ) { askNotif.launch(Manifest.permission.POST_NOTIFICATIONS) }
                }

                Section("Swipe actions") {
                    val left by Mail.prefs.swipeLeft.collectAsStateWithLifecycle()
                    val right by Mail.prefs.swipeRight.collectAsStateWithLifecycle()
                    val opts = listOf("read" to "Read / unread", "archive" to "Archive", "delete" to "Delete", "none" to "Nothing")
                    for ((isRight, cur) in listOf(true to right, false to left)) {
                        Text(if (isRight) "Swipe right" else "Swipe left", fontWeight = FontWeight.SemiBold)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            opts.forEach { (id, label) -> GlassChip(hz, cur == id, label) { Mail.prefs.setSwipe(isRight, id) } }
                        }
                    }
                    Text("Archive applies in the inbox; in other folders it does nothing.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                Section("Message list") {
                    val densityId by Mail.prefs.density.collectAsStateWithLifecycle()
                    val style by Mail.prefs.listStyle.collectAsStateWithLifecycle()
                    Text("Style", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassChip(hz, style != "cards", "Grouped") { Mail.prefs.setListStyle("grouped") }
                        GlassChip(hz, style == "cards", "Cards") { Mail.prefs.setListStyle("cards") }
                    }
                    Text("Size", fontWeight = FontWeight.SemiBold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RowDensity.entries.forEach { d -> GlassChip(hz, densityId == d.id, d.label) { Mail.prefs.setDensity(d.id) } }
                    }
                    // A live preview of the chosen style and size, unread above read.
                    val d = RowDensity.of(densityId)
                    val demo = accounts.firstOrNull()
                    val now = remember { System.currentTimeMillis() }
                    val samples = listOf(
                        app.onebox.data.MailItem(demo?.id ?: "", "INBOX", 2L, "Alex Rivera", "alex@example.com", "", "Dinner on Friday?", now, seen = false, flagged = false, snippet = "Thought we could try the new place on the corner, around 7?"),
                        app.onebox.data.MailItem(demo?.id ?: "", "INBOX", 1L, "Weekly digest", "news@example.com", "", "Your week in review", now - 3_600_000L, seen = true, flagged = false, snippet = "Five stories you might have missed this week."),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(if (style == "cards") d.gap else 0.dp)) {
                        samples.forEachIndexed { i, m ->
                            if (style == "cards") MailRow(m, demo, showAccount = accounts.size > 1, d = d) {}
                            else ListRow(m, demo, accounts.size > 1, d, sheetShape(i == 0, i == samples.lastIndex, d.corner), divider = i > 0) {}
                        }
                    }
                }

                Section("Offline mail") {
                    val size by Mail.prefs.cacheSize.collectAsStateWithLifecycle()
                    var stats by remember { mutableIntStateOf(0) }
                    val (count, bytes) = remember(stats, tick) { if (Mail.isReady()) Mail.bodies.count() to Mail.bodies.bytes() else 0 to 0L }
                    Text(
                        "Onebox keeps the newest messages of each account on this phone, so they open instantly and without a connection. " +
                            "The newest ${Mail.FIRST_BATCH} are saved first; the rest follow quietly in the background.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("Messages kept per account", fontWeight = FontWeight.SemiBold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(10, 25, 50, 100, 200).forEach { n ->
                            GlassChip(hz, size == n, "$n") {
                                Mail.prefs.setCacheSize(n)
                                Mail.accounts.value.forEach { Mail.prefetchBodies(it) }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "$count message${if (count == 1) "" else "s"} stored · ${"%.1f".format(bytes / 1_048_576.0)} MB",
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        GlassSmallButton("Clear", color = MaterialTheme.colorScheme.error) {
                            Mail.clearBodyCache(); stats++
                            Mail.accounts.value.forEach { Mail.prefetchBodies(it) }
                        }
                    }
                    Text(
                        "Stored in Onebox's private storage; nothing is saved to your gallery or backups. Larger sizes use more space and data.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Section("Images") {
                    val always by Mail.prefs.imagesAlways.collectAsStateWithLifecycle()
                    val trusted by Mail.prefs.trustedSenders.collectAsStateWithLifecycle()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Always show images", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Off (recommended): remote images stay blocked until you tap Show images, or choose Always from sender in a message. " +
                                    "On: every image in every email loads automatically.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        GlassSwitch(always, Modifier.padding(start = 12.dp)) { on -> if (on) confirmImages = true else Mail.prefs.setImagesAlways(false) }
                    }
                    if (always) Text(
                        "Warning: senders and advertisers can see when you open their mail, roughly where you are, and which device you use.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    )
                    if (trusted.isNotEmpty()) {
                        Text("Always shown for ${trusted.size} sender${if (trusted.size == 1) "" else "s"}", fontWeight = FontWeight.SemiBold)
                        trusted.sorted().forEach { addr ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(addr, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                GlassSmallButton("Remove", color = MaterialTheme.colorScheme.error) { Mail.prefs.setTrusted(addr, false) }
                            }
                        }
                    }
                }

                Section("Appearance") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("system" to "System", "light" to "Light", "dark" to "Dark", "black" to "Black").forEach { (id, label) ->
                            GlassChip(hz, theme == id, label) { Mail.prefs.setTheme(id) }
                        }
                    }
                }

                Section("About") {
                    Text("Onebox $versionName", fontWeight = FontWeight.SemiBold)
                    Text("A deliberately simple mail app: one inbox for all your accounts.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    when (val u = update) {
                        is UpdateChecker.Result.Found -> {
                            Text("Version ${u.release.versionName} is available.", fontWeight = FontWeight.SemiBold)
                            if (u.release.notes.isNotBlank()) Text(u.release.notes.take(400), style = MaterialTheme.typography.bodySmall)
                            GlassPillButton(hz, null, "Download the update") {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u.release.apkUrl)))
                            }
                            Text("Open the downloaded file and Android installs it over this version; your accounts stay.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        UpdateChecker.Result.UpToDate -> Text("You have the latest version.", style = MaterialTheme.typography.bodySmall)
                        is UpdateChecker.Result.Failed -> Text(u.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        null -> {}
                    }
                    if (update !is UpdateChecker.Result.Found) GlassPillButton(hz, null, if (checking) "Checking…" else "Check for updates", enabled = !checking) {
                        checking = true
                        scope.launch {
                            update = withContext(Dispatchers.IO) { UpdateChecker.check(versionCode) }
                            checking = false
                        }
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }

    if (confirmImages) AlertDialog(
        onDismissRequest = { confirmImages = false },
        title = { Text("Always load images?") },
        text = {
            Text(
                "Remote images are how senders track you: each one tells them that you opened the email, when, your approximate location and your device, " +
                    "and spam and phishing senders use it to confirm your address is real. Onebox blocks them by default for this reason.\n\n" +
                    "Only turn this on if you accept that for every email, from every sender. \"Always from sender\" in a message is safer.",
            )
        },
        confirmButton = { TextButton(onClick = { Mail.prefs.setImagesAlways(true); confirmImages = false }) { Text("Load all images", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmImages = false }) { Text("Keep blocking") } },
    )

    removing?.let { a ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${a.email}?") },
            text = { Text("Its mail disappears from Onebox and the app password is deleted from this phone. Nothing is deleted on the server.") },
            confirmButton = { TextButton(onClick = { Mail.removeAccount(a.id); removing = null; Push.ensure(ctx) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

private fun statusText(s: PushStatus?, push: Boolean) = when {
    !push -> "Checks about every 15 minutes"
    s == PushStatus.Live -> "Live: new mail arrives instantly"
    s == PushStatus.Polling -> "This server has no push; checked every 2 minutes"
    s == PushStatus.Connecting -> "Connecting…"
    s == PushStatus.Offline -> "Waiting for a connection"
    s is PushStatus.Error -> "Can't connect: ${s.message}"
    else -> "Starting…"
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().glassCard(RoundedCornerShape(26.dp), 26.dp).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun CheckRow(ok: Boolean, title: String, okText: String, fixText: String, onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).then(if (ok) Modifier else Modifier.tap(onFix)), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(22.dp).clip(CircleShape).background(if (ok) Color(0xFF34C759) else Color(0xFFFFB020)),
            contentAlignment = Alignment.Center,
        ) { Text(if (ok) "✓" else "!", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium) }
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(if (ok) okText else fixText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

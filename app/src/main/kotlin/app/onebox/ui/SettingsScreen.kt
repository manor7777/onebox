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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.Quiet
import app.onebox.data.Account
import app.onebox.data.PushStatus
import app.onebox.mail.Mail
import app.onebox.push.Push
import app.onebox.update.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(onBack: () -> Unit, onAddAccount: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts by Mail.accounts.collectAsStateWithLifecycle()
    val status by Mail.status.collectAsStateWithLifecycle()
    val push by Mail.prefs.push.collectAsStateWithLifecycle()
    val theme by Mail.prefs.theme.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<Account?>(null) }
    var confirmImages by remember { mutableStateOf(false) }
    var showQuiet by remember { mutableStateOf(false) }
    var showSenders by remember { mutableStateOf(false) }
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

    ScrollPage("Settings", onBack) {
        Section("Accounts") {
            if (accounts.isEmpty()) Text("No accounts yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            accounts.forEach { a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(Color(a.color)))
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(a.tag, style = MaterialTheme.typography.titleMedium)
                        Small(a.email)
                        Text(
                            statusText(status[a.id], push), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = if (status[a.id] is PushStatus.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LineButton("Remove", color = MaterialTheme.colorScheme.error) { removing = a }
                }
            }
            LineButton("Add account", icon = Icons.Outlined.PersonAdd, onClick = onAddAccount)
        }

        Section("Instant mail") {
            SwitchRow(
                "Push (IMAP IDLE)",
                "Keeps a connection open to each mail server, so new mail arrives in seconds instead of every 15 minutes. " +
                    "Android requires a notification while it runs, so Onebox keeps it as quiet as possible (no sound, no status bar icon). You can hide it completely below. " +
                    "Off: Onebox checks about every 15 minutes.",
                push,
            ) { Mail.prefs.setPush(it); Push.ensure(ctx) }
            LineButton("Hide the \"Instant mail\" notification") {
                // The push service keeps running with the channel off; Android just stops showing the notification.
                ctx.startActivity(
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, app.onebox.push.Notifier.CH_PUSH),
                )
            }
            Small("Opens the \"Push service\" notification settings: turn it off and the notification disappears while instant mail keeps working. " +
                    "(It can still be seen under Android's active apps list.)")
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
            val quiet by Mail.prefs.quietSenders.collectAsStateWithLifecycle()
            val subjects by Mail.prefs.quietSubjects.collectAsStateWithLifecycle()
            val n = (quiet + subjects.map(Quiet::senderOf)).size
            if (n > 0) SendersRow("Quiet senders", if (subjects.isEmpty()) "No notifications from" else "No or fewer notifications from", n) { showQuiet = true }
        }

        Section("Swipe actions") {
            val left by Mail.prefs.swipeLeft.collectAsStateWithLifecycle()
            val right by Mail.prefs.swipeRight.collectAsStateWithLifecycle()
            val opts = listOf("read" to "Read / unread", "archive" to "Archive", "delete" to "Delete", "none" to "Nothing")
            for ((isRight, cur) in listOf(true to right, false to left)) {
                Text(if (isRight) "Swipe right" else "Swipe left", style = MaterialTheme.typography.titleMedium)
                Wrap {
                    opts.forEach { (id, label) -> ChoiceChip(cur == id, label) { Mail.prefs.setSwipe(isRight, id) } }
                }
            }
            Small("Archive applies in the inbox; in other folders it does nothing.")
        }

        Section("Message list") {
            val densityId by Mail.prefs.density.collectAsStateWithLifecycle()
            val style by Mail.prefs.listStyle.collectAsStateWithLifecycle()
            Text("Style", style = MaterialTheme.typography.titleMedium)
            Wrap {
                ChoiceChip(style != "cards", "Grouped") { Mail.prefs.setListStyle("grouped") }
                ChoiceChip(style == "cards", "Cards") { Mail.prefs.setListStyle("cards") }
            }
            Text("Size", style = MaterialTheme.typography.titleMedium)
            Wrap {
                RowDensity.entries.forEach { d -> ChoiceChip(densityId == d.id, d.label) { Mail.prefs.setDensity(d.id) } }
            }
            // A live preview of the chosen style and size, unread above read.
            val d = RowDensity.of(densityId)
            val demo = accounts.firstOrNull()
            val now = remember { System.currentTimeMillis() }
            val samples = listOf(
                app.onebox.data.MailItem(demo?.id ?: "", "INBOX", 2L, "Alex Rivera", "alex@example.com", "", "Dinner on Friday?", now, seen = false, flagged = false, snippet = "Thought we could try the new place on the corner, around 7?"),
                app.onebox.data.MailItem(demo?.id ?: "", "INBOX", 1L, "Weekly digest", "news@example.com", "", "Your week in review", now - 3_600_000L, seen = true, flagged = false, snippet = "Five stories you might have missed this week."),
            )
            val cards = style == "cards"
            Column(
                Modifier.panel(MaterialTheme.colorScheme.background).padding(if (cards) 10.dp else 0.dp),
                verticalArrangement = Arrangement.spacedBy(if (cards) d.gap else 0.dp),
            ) {
                samples.forEachIndexed { i, m ->
                    if (cards) MailRow(m, demo, showAccount = accounts.size > 1, d = d) {}
                    else ListRow(m, demo, accounts.size > 1, d, divider = i > 0) {}
                }
            }
        }

        Section("Offline mail") {
            val size by Mail.prefs.cacheSize.collectAsStateWithLifecycle()
            var stats by remember { mutableIntStateOf(0) }
            val (count, bytes) = remember(stats, tick) { if (Mail.isReady()) Mail.bodies.count() to Mail.bodies.bytes() else 0 to 0L }
            Small("Onebox keeps the newest messages of each account on this phone, so they open instantly and without a connection. " +
                    "The newest ${Mail.FIRST_BATCH} are saved first; the rest follow quietly in the background.")
            Text("Messages kept per account", style = MaterialTheme.typography.titleMedium)
            Wrap {
                listOf(10, 25, 50, 100, 200).forEach { n ->
                    ChoiceChip(size == n, "$n") {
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
                LineButton("Clear", color = MaterialTheme.colorScheme.error) {
                    Mail.clearBodyCache(); stats++
                    Mail.accounts.value.forEach { Mail.prefetchBodies(it) }
                }
            }
            Small("Stored in Onebox's private storage; nothing is saved to your gallery or backups. Larger sizes use more space and data.")
        }

        Section("Images") {
            val always by Mail.prefs.imagesAlways.collectAsStateWithLifecycle()
            val trusted by Mail.prefs.trustedSenders.collectAsStateWithLifecycle()
            SwitchRow(
                "Always show images",
                "Off (recommended): remote images stay blocked until you tap Show images, or choose Always from sender in a message. " +
                    "On: every image in every email loads automatically.",
                always,
            ) { on -> if (on) confirmImages = true else Mail.prefs.setImagesAlways(false) }
            if (always) Text(
                "Warning: senders and advertisers can see when you open their mail, roughly where you are, and which device you use.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            )
            if (trusted.isNotEmpty()) SendersRow("Allowed senders", "Images always show for", trusted.size) { showSenders = true }
        }

        Section("Appearance") {
            val accent by Mail.prefs.accent.collectAsStateWithLifecycle()
            val corners by Mail.prefs.corners.collectAsStateWithLifecycle()
            Text("Accent", style = MaterialTheme.typography.titleMedium)
            Wrap {
                AccentPresets.forEach { (name, hex) -> Swatch(name, hex, accent == hex) { Mail.prefs.setAccent(hex) } }
                ChoiceChip(accent == "dynamic", "Wallpaper") { Mail.prefs.setAccent("dynamic") }
            }
            Text("Theme", style = MaterialTheme.typography.titleMedium)
            Wrap {
                listOf("system" to "System", "light" to "Light", "dark" to "Dark", "black" to "Black").forEach { (id, label) ->
                    ChoiceChip(theme == id, label) { Mail.prefs.setTheme(id) }
                }
            }
            Text("Corners", style = MaterialTheme.typography.titleMedium)
            Wrap {
                listOf(CORNERS_SQUARE to "Square", CORNERS_SOFT to "Soft").forEach { (id, label) -> ChoiceChip(corners == id, label) { Mail.prefs.setCorners(id) } }
            }
        }

        Section("About") {
            Text("Onebox $versionName", style = MaterialTheme.typography.titleMedium)
            Small("A deliberately simple mail app: one inbox for all your accounts.")
            when (val u = update) {
                is UpdateChecker.Result.Found -> {
                    Text("Version ${u.release.versionName} is available.", style = MaterialTheme.typography.titleMedium)
                    if (u.release.notes.isNotBlank()) Text(u.release.notes.take(400), style = MaterialTheme.typography.bodySmall)
                    SolidButton("Download the update") {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u.release.apkUrl)))
                    }
                    Small("Open the downloaded file and Android installs it over this version; your accounts stay.")
                }
                UpdateChecker.Result.UpToDate -> Text("You have the latest version.", style = MaterialTheme.typography.bodySmall)
                is UpdateChecker.Result.Failed -> Text(u.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                null -> {}
            }
            if (update !is UpdateChecker.Result.Found) LineButton(if (checking) "Checking…" else "Check for updates", enabled = !checking) {
                checking = true
                scope.launch {
                    update = withContext(Dispatchers.IO) { UpdateChecker.check(versionCode) }
                    checking = false
                }
            }
        }
    }

    if (confirmImages) PlainDialog(
        "Always load images?", { confirmImages = false },
        buttons = {
            LineButton("Load all images", color = MaterialTheme.colorScheme.error) { Mail.prefs.setImagesAlways(true); confirmImages = false }
            SolidButton("Keep blocking") { confirmImages = false }
        },
    ) {
        Text(
            "Remote images are how senders track you: each one tells them that you opened the email, when, your approximate location and your device, " +
                "and spam and phishing senders use it to confirm your address is real. Onebox blocks them by default for this reason.\n\n" +
                "Only turn this on if you accept that for every email, from every sender. \"Always from sender\" in a message is safer.",
        )
    }

    if (showSenders) PlainDialog("Allowed senders", { showSenders = false }, buttons = { SolidButton("Done") { showSenders = false } }) { AllowedSenders() }
    if (showQuiet) PlainDialog("Quiet senders", { showQuiet = false }, buttons = { SolidButton("Done") { showQuiet = false } }) { QuietSenders() }

    removing?.let { a ->
        PlainDialog(
            "Remove ${a.email}?", { removing = null },
            buttons = {
                LineButton("Cancel") { removing = null }
                SolidButton("Remove") { Mail.removeAccount(a.id); removing = null; Push.ensure(ctx) }
            },
        ) { Text("Its mail disappears from Onebox and the app password is deleted from this phone. Nothing is deleted on the server.") }
    }
}

/** One row for a list of senders, however many there are: the list itself opens over the page. */
@Composable
private fun SendersRow(title: String, about: String, count: Int, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Small("$about $count sender${if (count == 1) "" else "s"}")
    }
    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The senders whose images always show. */
@Composable
internal fun AllowedSenders() = SenderList(Mail.prefs.trustedSenders.collectAsStateWithLifecycle().value) { Mail.prefs.setTrusted(it, false) }

/** The senders that are quiet, and those that are for some subjects. */
@Composable
internal fun QuietSenders() {
    val senders by Mail.prefs.quietSenders.collectAsStateWithLifecycle()
    val rules by Mail.prefs.quietSubjects.collectAsStateWithLifecycle()
    val bySubject = rules.associateBy { "${Quiet.senderOf(it)}: “${Quiet.wordsOf(it)}”" }
    SenderList(senders + bySubject.keys) { l -> bySubject[l]?.let { Mail.prefs.setQuietSubject(it, false) } ?: Mail.prefs.setQuiet(l, false) }
}

/** Senders, each with a way to remove it, and a search once the list is long. */
@Composable
private fun SenderList(trusted: Set<String>, onRemove: (String) -> Unit) {
    var find by remember { mutableStateOf("") }
    val searchable = trusted.size > 6
    val shown = remember(trusted, find, searchable) { trusted.filter { !searchable || it.contains(find.trim(), ignoreCase = true) }.sorted() }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (searchable) Field(find, { find = it }, "Find a sender", KeyboardType.Email)
        if (shown.isEmpty()) Small(if (trusted.isEmpty()) "No senders left." else "No sender matches.")
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
            items(shown, key = { it }) { addr ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(addr, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    IconButton({ onRemove(addr) }) { Icon(Icons.Outlined.Close, "Remove $addr", Modifier.size(20.dp)) }
                }
            }
        }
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

/** A group of settings: its name in small capitals, then a flat card. */
@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Eyebrow(title, Modifier.padding(top = 14.dp))
    Column(Modifier.fillMaxWidth().panel().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

/** An accent to choose, in the shade it has in this theme. */
@Composable
private fun Swatch(name: String, hex: String, on: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val palette = Palette(parseAccent(hex)!!.toArgb(), LocalPalette.current.dark)
    Box(
        Modifier.size(44.dp).clip(MaterialTheme.shapes.small).background(Color(palette.accent))
            .border(if (on) 2.dp else 1.dp, if (on) c.onSurface else c.outline, MaterialTheme.shapes.small)
            .selectable(on, role = Role.RadioButton, onClick = onClick).semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) { if (on) Icon(Icons.Outlined.Check, null, Modifier.size(20.dp), tint = Color(palette.onAccent)) }
}

@Composable
private fun CheckRow(ok: Boolean, title: String, okText: String, fixText: String, onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).then(if (ok) Modifier else Modifier.clickable(onClick = onFix)), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (ok) Icons.Outlined.Check else Icons.Outlined.WarningAmber, null, Modifier.size(22.dp),
            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        Column(Modifier.padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Small(if (ok) okText else fixText)
        }
    }
}

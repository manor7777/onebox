package app.onebox.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.onebox.data.FolderRef
import app.onebox.data.MailItem
import app.onebox.data.Reply
import app.onebox.mail.Mail
import kotlinx.coroutines.launch

/** Something the activity was asked to open (a notification tap, a mailto: link). */
sealed interface Launch {
    data class Open(val key: String) : Launch
    data class Compose(val to: String, val cc: String = "", val subject: String, val body: String) : Launch
}

/** A draft for the compose screen. */
data class Draft(
    val accountId: String? = null, val to: String = "", val cc: String = "", val subject: String = "",
    val body: String = "", val inReplyTo: String? = null, val references: String? = null,
    /** Names the saved copy, which takes over from the fields above once there is one. */
    val id: String = java.util.UUID.randomUUID().toString(),
)

sealed interface Screen {
    data class Message(val key: String) : Screen
    data class Compose(val draft: Draft) : Screen
    data object Drafts : Screen
    class Search(val state: SearchState) : Screen
    data object AddAccount : Screen
    data object Settings : Screen
}

/** Navigation that survives rotation: the pages stacked over the inbox, and which folder the inbox shows. */
class Nav : ViewModel() {
    val stack = mutableStateListOf<Screen>()
    /** null = the unified inbox. */
    var folder by mutableStateOf<FolderRef?>(null)
    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
}

@Composable
fun AppRoot(launch: Launch?, onLaunched: () -> Unit) {
    val nav = viewModel<Nav>()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val accounts by Mail.accounts.collectAsStateWithLifecycle()

    LaunchedEffect(launch) {
        when (launch) {
            is Launch.Open -> { nav.stack.clear(); nav.push(Screen.Message(launch.key)) }
            is Launch.Compose -> nav.push(Screen.Compose(Draft(to = launch.to, cc = launch.cc, subject = launch.subject, body = launch.body)))
            null -> {}
        }
        if (launch != null) onLaunched()
    }
    // Ask for notifications once there is mail to notify about (Android 13+ asks the user).
    val askNotif = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(accounts.isNotEmpty()) {
        if (accounts.isNotEmpty() && androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            askNotif.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    // Errors and confirmations from the mail layer.
    LaunchedEffect(Unit) {
        Mail.messages.collect { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show() }
    }

    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    BackHandler(enabled = !drawer.isOpen && nav.stack.isNotEmpty()) { nav.pop() }
    BackHandler(enabled = !drawer.isOpen && nav.stack.isEmpty() && nav.folder != null) { nav.folder = null }

    fun myAddresses(item: MailItem) = Mail.account(item.accountId)?.let { listOf(it.email, it.username) }.orEmpty()

    fun reply(item: MailItem, body: String, all: Boolean, forward: Boolean) {
        val quoted = "\n\nOn ${app.onebox.data.TextUtil.fullDate(item.date)}, ${item.fromName} <${item.fromAddr}> wrote:\n" + app.onebox.data.TextUtil.quote(body)
        nav.push(
            Screen.Compose(
                if (forward) Draft(
                    accountId = item.accountId, subject = app.onebox.data.TextUtil.forwardSubject(item.subject),
                    body = "\n\n---------- Forwarded message ----------\nFrom: ${item.fromName} <${item.fromAddr}>\nDate: ${app.onebox.data.TextUtil.fullDate(item.date)}\nSubject: ${item.subject}\nTo: ${item.to}\n\n$body",
                ) else Draft(
                    accountId = item.accountId, to = Reply.recipient(item),
                    cc = if (all) Reply.allCc(item, myAddresses(item)).joinToString(", ") else "",
                    subject = app.onebox.data.TextUtil.replySubject(item.subject), body = quoted, inReplyTo = item.messageId,
                    references = Reply.references(Mail.bodies.get(item.accountId, item.key)?.references, item.messageId),
                ),
            ),
        )
    }

    // The Surface sets the default text and icon colour for everything below (else Text without a colour is black).
    androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
    Box(Modifier.fillMaxSize()) {
        ModalNavigationDrawer(
            drawerState = drawer,
            gesturesEnabled = nav.stack.isEmpty(),
            scrimColor = Color.Black.copy(alpha = 0.5f),
            drawerContent = {
                FolderDrawer(
                    accounts = accounts, selected = nav.folder,
                    onSelect = { ref -> nav.folder = ref; scope.launch { drawer.close() } },
                    onAddAccount = { scope.launch { drawer.close() }; nav.push(Screen.AddAccount) },
                    onSettings = { scope.launch { drawer.close() }; nav.push(Screen.Settings) },
                    onDrafts = { scope.launch { drawer.close() }; nav.push(Screen.Drafts) },
                )
            },
        ) {
            InboxScreen(
                folder = nav.folder,
                onMenu = { scope.launch { drawer.open() } },
                onOpen = { nav.push(Screen.Message(it.key)) },
                onCompose = { nav.push(Screen.Compose(Draft())) },
                onAddAccount = { nav.push(Screen.AddAccount) },
                onSearch = { nav.push(Screen.Search(SearchState(nav.folder).apply { type("") })) },
            )
        }
        AnimatedContent(
            targetState = nav.stack.lastOrNull(),
            transitionSpec = {
                val forward = targetState != null && (initialState == null || nav.stack.size > 1 && nav.stack.contains(initialState))
                if (forward) (slideInHorizontally(tween(260)) { it / 3 } + fadeIn(tween(200))) togetherWith fadeOut(tween(160))
                else fadeIn(tween(160)) togetherWith (slideOutHorizontally(tween(240)) { it / 3 } + fadeOut(tween(200)))
            },
            label = "pages",
        ) { s ->
            when (s) {
                null -> {}
                is Screen.Message -> MessageScreen(
                    key = s.key, onBack = { nav.pop() },
                    onReply = { item, body, all -> reply(item, body, all, forward = false) },
                    onForward = { item, body -> reply(item, body, all = false, forward = true) },
                )
                is Screen.Compose -> ComposeScreen(s.draft, onClose = { nav.pop() })
                Screen.Drafts -> DraftsScreen(onBack = { nav.pop() }, onOpen = { nav.push(Screen.Compose(Draft(accountId = it.accountId, id = it.id))) })
                is Screen.Search -> SearchScreen(s.state, onBack = { nav.pop() }, onOpen = { nav.push(Screen.Message(it.key)) })
                Screen.AddAccount -> AddAccountScreen(onDone = { nav.pop() })
                Screen.Settings -> SettingsScreen(onBack = { nav.pop() }, onAddAccount = { nav.push(Screen.AddAccount) })
            }
        }
        UndoBar(Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
    }
    }
}

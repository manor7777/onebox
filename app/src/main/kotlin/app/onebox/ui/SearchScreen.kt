package app.onebox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.FolderRef
import app.onebox.data.Folders
import app.onebox.data.MailItem
import app.onebox.data.MailSearch
import app.onebox.mail.Mail
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** One search, kept while you open what it found. [folder] is the list it was started from (null = the unified inbox). */
class SearchState(val folder: FolderRef?) {
    var query by mutableStateOf("")
    var everywhere by mutableStateOf(false); private set
    /** Looking in [archive] rather than in [folder]. */
    var inArchive by mutableStateOf(false); private set
    /** The archive that goes with [folder]: of its account, or of all. Null if it is one itself or there is none. */
    val archive: FolderRef? = when {
        folder == null -> FolderRef.unifiedArchive
        folder.isUnified -> FolderRef.unifiedArchive.takeIf { it != folder }
        else -> Mail.folders.value[folder.accountId]?.let { l -> Folders.archive(l, Mail.accounts.value.firstOrNull { it.id == folder.accountId }?.isGmail == true) }
            ?.takeIf { it.fullName != folder.fullName }?.let { FolderRef(folder.accountId, it.fullName, "Archive") }
    }
    private val where get() = if (inArchive) archive else folder
    var busy by mutableStateOf(false)
    /** What the servers were last asked; null if they weren't yet. */
    var asked by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    /** One for all searches, so one that was left can't fill in the results of the next. */
    private companion object { var job: Job? = null }

    /** While typing: what is on the phone. */
    fun type(q: String) {
        query = q
        stop()
        Mail.found.value = Mail.searchHere(where, q, everywhere)
    }

    fun scope(all: Boolean, archived: Boolean = false) {
        if (all == everywhere && archived == inArchive) return
        everywhere = all; inArchive = archived
        val again = asked != null
        type(query)
        if (again) ask()
    }

    /** The Search key: the servers too. */
    fun ask() {
        val q = query
        if (MailSearch.words(q).isEmpty()) return
        stop()
        busy = true; asked = q
        val all = everywhere; val ref = where
        job = Mail.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val (hits, e) = Mail.searchServers(ref, q, all)
            Mail.found.value = MailSearch.unique(MailSearch.merge(Mail.found.value, hits))
            error = e; busy = false
        }
    }

    fun stop() { job?.cancel(); busy = false; asked = null; error = null }
}

/** Search: matches on the phone show while you type; the Search key also asks the mail servers, so old mail is found too. */
@Composable
fun SearchScreen(state: SearchState, onBack: () -> Unit, onOpen: (MailItem) -> Unit) {
    val accounts by Mail.accounts.collectAsStateWithLifecycle()
    val found by Mail.found.collectAsStateWithLifecycle()
    val byId = accounts.associateBy { it.id }
    val density = RowDensity.of(Mail.prefs.density.collectAsStateWithLifecycle().value)
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (state.query.isEmpty()) runCatching { focus.requestFocus() } }
    fun ask() { keyboard?.hide(); state.ask() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().imePadding()) {
        PageHeader("Search", leading = { SquareButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back") { state.stop(); onBack() } })
        Column(Modifier.padding(horizontal = Gutter), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.focusRequester(focus)) {
                Field(state.query, state::type, "Name, subject or words", KeyboardType.Text, trailing = { if (state.query.isNotBlank()) TextAction("Search") { ask() } }, onSearch = { ask() })
            }
            Wrap {
                ChoiceChip(!state.everywhere && !state.inArchive, state.folder?.label ?: "Inbox") { state.scope(false) }
                if (state.archive != null) ChoiceChip(state.inArchive, "Archive") { state.scope(false, archived = true) }
                ChoiceChip(state.everywhere, "All mail") { state.scope(true) }
            }
        }
        Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(2.dp)) { if (state.busy) LoadingLine() }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), rememberLazyListState(), contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
            val says = when {
                state.query.isBlank() -> null
                state.error != null -> "Not everything could be searched. ${state.error}"
                state.busy -> if (found.isEmpty()) "Searching…" else null
                state.asked == null -> if (found.isEmpty()) "Nothing on this phone. Tap Search to look on the server." else "On this phone. Tap Search to look on the server too."
                found.isEmpty() -> "No mail found."
                else -> null
            }
            if (says != null) item(key = "says") {
                Small(says, Modifier.padding(horizontal = Gutter, vertical = 12.dp), color = if (state.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            itemsIndexed(found, key = { _, m -> m.key }) { i, m ->
                ListRow(m, byId[m.accountId], accounts.size > 1, density, divider = i > 0) { onOpen(m) }
            }
        }
    }
}

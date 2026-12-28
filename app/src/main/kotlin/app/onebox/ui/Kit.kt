package app.onebox.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The app's look, in one place, shared with Foyer and Larder: flat matte surfaces, hairline borders, light spaced capitals, one
 * accent. Pages use these instead of Material's own buttons and chips, whose pill shapes don't follow the theme's corners.
 */

/** Side margin of every page. */
val Gutter = 18.dp

/** A flat card: panel colour, hairline, the theme's corners. */
@Composable
fun Modifier.panel(color: Color = MaterialTheme.colorScheme.surfaceContainer): Modifier {
    val shape = MaterialTheme.shapes.medium
    return clip(shape).background(color).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
}

/** A tap with no press ripple. */
fun Modifier.tap(onClick: () -> Unit): Modifier = this.composed {
    clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
}

/** The title row of every page: light spaced capitals, with square buttons at the sides. */
@Composable
fun PageHeader(title: String?, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 8.dp).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading?.invoke()
        if (title == null) Spacer(Modifier.weight(1f))
        else Text(
            title.uppercase(), Modifier.weight(1f).padding(start = if (leading == null) 0.dp else 6.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 3.2.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

/** A page opened over the inbox: header with Back, then a scrolling column with the page's margins. */
@Composable
fun ScrollPage(
    title: String?, onBack: () -> Unit, modifier: Modifier = Modifier,
    backIcon: ImageVector = Icons.AutoMirrored.Outlined.ArrowBack, backLabel: String = "Back", spacing: androidx.compose.ui.unit.Dp = 12.dp,
    actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) = Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
    PageHeader(title, leading = { SquareButton(backIcon, backLabel, onClick = onBack) }, actions = actions)
    Column(
        Modifier.weight(1f).fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(start = Gutter, end = Gutter, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(spacing), content = content,
    )
}

/** A small label over a group: spaced capitals in the accent. */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier) = Text(
    text.uppercase(), modifier.semantics { heading() }, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 2.2.sp),
)

@Composable
fun Hairline(modifier: Modifier = Modifier) = HorizontalDivider(modifier, color = MaterialTheme.colorScheme.outlineVariant)

/** A square icon button with a hairline. [on] shows it switched on, in the accent. */
@Composable
fun SquareButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, on: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    Box(
        modifier.size(44.dp).clip(shape).background(c.surface).border(1.dp, if (on) c.primary else c.outlineVariant, shape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(20.dp), tint = if (on) c.primary else c.onSurface) }
}

@Composable
private fun RowScope.ButtonContent(icon: ImageVector?, label: String) {
    if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
    Text(label, maxLines = 1)
}

/** The main action of a group: solid accent. */
@Composable
fun SolidButton(label: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, modifier.heightIn(min = 44.dp), enabled, MaterialTheme.shapes.small, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)) { ButtonContent(icon, label) }

/** Every other action: a quiet panel with an outline. */
@Composable
fun LineButton(
    label: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit,
) = OutlinedButton(
    onClick, modifier.heightIn(min = 44.dp), enabled, MaterialTheme.shapes.small,
    ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = color),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (enabled) 1f else 0.4f)),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
) { ButtonContent(icon, label) }

/** An action that is only its label, in the accent. */
@Composable
fun TextAction(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    TextButton(onClick, modifier.heightIn(min = 44.dp), shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(horizontal = 12.dp)) { Text(label) }

/** One of a set of options: solid accent when chosen. */
@Composable
fun ChoiceChip(selected: Boolean, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val bg by animateColorAsState(if (selected) c.primary else c.surfaceContainerHigh, tween(160), label = "chip")
    Box(
        modifier.heightIn(min = 44.dp).clip(shape).background(bg).border(1.dp, if (selected) c.primary else c.outline, shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (selected) c.onPrimary else c.onSurface, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Chips or buttons side by side, going on to another line when they don't fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Wrap(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** A setting that is on or off, with what it does underneath. The whole row switches it. */
@Composable
fun SwitchRow(title: String, about: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Small(about)
        }
        Switch(on, null)
    }
}

/** Quiet explaining text. */
@Composable
fun Small(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines: Int = Int.MAX_VALUE) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

/** The bar docked at the bottom of the screen: matte, with a hairline along its top. */
@Composable
fun DockedBar(content: @Composable RowScope.() -> Unit) = Column(Modifier.fillMaxWidth().background(Color(LocalPalette.current.bar))) {
    Hairline()
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Gutter, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = content,
    )
}

/** Something is loading: a thin line across the page. */
@Composable
fun LoadingLine(modifier: Modifier = Modifier) = LinearProgressIndicator(modifier.fillMaxWidth().height(2.dp), trackColor = MaterialTheme.colorScheme.outlineVariant)

/** A plain dialog in the app's own shapes. */
@Composable
fun PlainDialog(title: String, onClose: () -> Unit, buttons: @Composable () -> Unit, body: @Composable () -> Unit) = AlertDialog(
    onDismissRequest = onClose, confirmButton = { Wrap { buttons() } }, title = { Text(title, style = MaterialTheme.typography.titleLarge) }, text = body,
    shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    titleContentColor = MaterialTheme.colorScheme.onSurface, textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** How far down the page rests while it refreshes, and the height of the panel above it. */
private val PullRest = 96.dp
private val PullPanelHeight = 88.dp

/**
 * Pull to refresh, as in Foyer: the whole page moves down with your finger and uncovers the wordmark, which opens up as you pull,
 * a line that fills, and what letting go will do. After a refresh it says how it went ([onRefresh]'s answer, or null to say
 * nothing) and the page springs back. A refresh that happens by itself never moves the page. [content] is told while a pulled refresh
 * is showing its own line, so it doesn't show a second one. Takes care of the status bar's space.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullPage(onRefresh: suspend () -> String?, modifier: Modifier = Modifier, content: @Composable (pulled: Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val pull = rememberPullToRefreshState()
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val shown by remember { derivedStateOf { pull.distanceFraction > 0f } }
    val past by remember { derivedStateOf { pull.distanceFraction >= 1f } }
    LaunchedEffect(past) { if (past && !running && result == null) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    LaunchedEffect(shown) { if (!shown) result = null }
    val bar = Color(LocalPalette.current.bar)
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    PullToRefreshBox(
        isRefreshing = running, state = pull,
        modifier = modifier.clipToBounds().drawBehind {
            val f = pull.distanceFraction
            if (f > 0f) drawRect(bar, size = Size(size.width, top.toPx() + f * PullRest.toPx()), alpha = (f * 4f).coerceAtMost(1f))
        },
        onRefresh = {
            running = true; result = null
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            scope.launch {
                try {
                    val least = launch { delay(800) } // so it can be read even when the answer comes at once
                    val said = onRefresh()
                    least.join()
                    result = said
                    if (said != null) delay(1000)
                } finally { running = false }
            }
        },
        indicator = {
            if (shown) Box(Modifier.matchParentSize().padding(top = top).clipToBounds()) {
                PullPanel(
                    { pull.distanceFraction }, running && result == null, result ?: if (running) "Refreshing" else if (past) "Release" else "Pull to refresh",
                    Modifier.graphicsLayer { translationY = pull.distanceFraction * PullRest.toPx() - PullPanelHeight.toPx() },
                )
            }
        },
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = pull.distanceFraction * PullRest.toPx() }.padding(top = top)) { content(running) }
    }
}

@Composable
private fun PullPanel(fraction: () -> Float, sweeping: Boolean, says: String, modifier: Modifier) {
    val t = fraction().coerceIn(0f, 1f)
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier.fillMaxWidth().height(PullPanelHeight),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically),
    ) {
        Text(
            "ONEBOX", Modifier.graphicsLayer { alpha = 0.35f + 0.65f * t }, maxLines = 1,
            style = MaterialTheme.typography.titleLarge.copy(letterSpacing = (4f + 10f * t).sp, fontWeight = FontWeight.Light),
        )
        Eyebrow(says, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        // Fills as you pull; while refreshing, a short piece runs from end to end. (Android's "remove animations" stills it.)
        val x = if (sweeping) rememberInfiniteTransition(label = "pull").animateFloat(
            0f, 1f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "sweep",
        ) else null
        Box(
            Modifier.size(140.dp, 2.dp).drawBehind {
                drawRect(track)
                val w = if (x != null) size.width * 0.4f else size.width * t
                drawRect(accent, Offset(if (x != null) (size.width - w) * x.value else 0f, 0f), Size(w, size.height))
            },
        )
    }
}

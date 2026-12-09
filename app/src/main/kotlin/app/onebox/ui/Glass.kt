package app.onebox.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.remember
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild

/**
 * Frosted-glass surface: blurs whatever sits under it in [hz] (Haze; real blur on API 31+, scrim fallback otherwise).
 * The AGSL lens/refraction layer is planned on top of this for API 33+.
 */
/**
 * True inside a page's scrolling content, which is itself the blur source ([Modifier.haze]). Haze forbids a blurring
 * child inside its own source (it throws), so [glass] there draws frosted glass without the live blur.
 */
val LocalInsideHazeSource = androidx.compose.runtime.staticCompositionLocalOf { false }

@Composable
fun Modifier.glass(
    hz: HazeState, shape: Shape = CircleShape,
    /** The shape's corner radius, for the rim light. null = a pill (half the short side), right for buttons and chips. */
    corner: androidx.compose.ui.unit.Dp? = null,
): Modifier {
    val surface = MaterialTheme.colorScheme.surface
    val onSurface = MaterialTheme.colorScheme.onSurface
    val base = if (LocalInsideHazeSource.current) {
        this.clip(shape).background(androidx.compose.ui.graphics.lerp(surface, onSurface, 0.06f).copy(alpha = 0.92f), shape)
    } else {
        this.hazeChild(
            state = hz,
            shape = shape,
            style = HazeStyle(backgroundColor = surface, tint = HazeTint(surface.copy(alpha = 0.40f)), blurRadius = 24.dp),
        ).clip(shape)
    }
    return base
        .border(1.dp, onSurface.copy(alpha = 0.10f), shape)
        .then(if (Build.VERSION.SDK_INT >= 33) Modifier.lensHighlight(corner) else Modifier)
}

/** How far the blur band runs on past the header before it has faded out completely. */
val ScrimFade = 24.dp

/**
 * A band of heavy frosted blur along the top or bottom edge, faded out towards the content, so stories scrolling under the
 * header buttons or the dock dissolve into a soft blur instead of showing sharp text beside them. The caller sets the height:
 * the header's full height plus [fade]. The band is fully blurred everywhere except its last [fade], so the header's buttons
 * always sit wholly inside the blur. (A fade sized as a share of the height used to start halfway down the chips.)
 */
@Composable
fun EdgeScrim(hz: HazeState, atTop: Boolean, modifier: Modifier = Modifier, fade: androidx.compose.ui.unit.Dp = ScrimFade) {
    val surface = MaterialTheme.colorScheme.surface
    val fadePx = with(androidx.compose.ui.platform.LocalDensity.current) { fade.toPx() }
    Box(
        modifier.fillMaxWidth()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                // Opaque mask where the glass should show, transparent where it fades into the page.
                val f = if (size.height > 0f) (fadePx / size.height).coerceIn(0f, 1f) else 0f
                val mask = if (atTop) Brush.verticalGradient(0f to Color.Black, (1f - f) to Color.Black, 1f to Color.Transparent)
                else Brush.verticalGradient(0f to Color.Transparent, f to Color.Black, 1f to Color.Black)
                drawRect(mask, blendMode = BlendMode.DstIn)
            }
            .hazeChild(
                state = hz, shape = RectangleShape,
                style = HazeStyle(backgroundColor = surface, tint = HazeTint(surface.copy(alpha = 0.55f)), blurRadius = 32.dp),
            ),
    )
}

// AGSL (API 33+): rim light that brightens toward the edge plus a soft top sheen, like light bending through glass.
private const val LENS_SRC = """
uniform float2 size;
uniform float radius;
half4 main(float2 p) {
    float r = min(radius, min(size.x, size.y) * 0.5);
    float2 q = abs(p - size * 0.5) - (size * 0.5 - float2(r));
    float d = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
    float rim = smoothstep(-7.0, 0.0, d);
    float sheen = (1.0 - p.y / size.y) * 0.05 * (1.0 - rim);
    float a = rim * 0.12 + sheen;
    return half4(a, a, a, a);
}
"""

@androidx.annotation.RequiresApi(33)
private fun Modifier.lensHighlight(corner: androidx.compose.ui.unit.Dp?): Modifier = drawWithCache {
    // If the shader fails to compile on some GPU/driver, skip the highlight instead of crashing.
    val brush = runCatching {
        val shader = RuntimeShader(LENS_SRC)
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("radius", corner?.toPx() ?: (minOf(size.width, size.height) / 2f))
        ShaderBrush(shader)
    }.getOrNull()
    onDrawWithContent { drawContent(); brush?.let { drawRect(it) } }
}

/** A tap with no press ripple: on the glass pills and chips the square ripple showed up before the press had finished. */
fun Modifier.tap(onClick: () -> Unit): Modifier = this.composed {
    clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onClick)
}

/**
 * A top-level page whose header (title row, chips) floats over its list in a frosted band, like For you. The header is measured,
 * so the blur always covers all of it (with or without chips, at any font size) and the list starts just below it. [content]
 * gets the header's height to use as the list's top padding.
 */
@Composable
fun GlassHeaderPage(
    hz: HazeState,
    header: @Composable ColumnScope.() -> Unit,
    /** Drawn over everything, header included (e.g. a "New stories" pill just below the header). */
    overlay: @Composable BoxScope.(headerHeight: androidx.compose.ui.unit.Dp) -> Unit = {},
    content: @Composable (headerHeight: androidx.compose.ui.unit.Dp) -> Unit,
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var headerPx by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val headerH = if (headerPx > 0) with(density) { headerPx.toDp() } else status + 64.dp
    Box(Modifier.fillMaxSize()) {
        // The content is the blur source: glass inside it must not blur (see LocalInsideHazeSource).
        androidx.compose.runtime.CompositionLocalProvider(LocalInsideHazeSource provides true) { content(headerH) }
        EdgeScrim(hz, atTop = true, Modifier.align(Alignment.TopCenter).height(headerH + ScrimFade))
        Column(
            Modifier.fillMaxWidth().onSizeChanged { headerPx = it.height }.padding(top = status + 4.dp).padding(bottom = 4.dp),
            content = header,
        )
        overlay(headerH)
    }
}

/** The title row every top-level page shares (same type size, height and icon position), so the pages line up when you switch between them. */
@Composable
fun PageHeaderRow(
    title: String, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        leading?.invoke()
        Text(
            title, Modifier.weight(1f).padding(start = if (leading == null) 8.dp else 0.dp),
            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

/** A choice chip in the glass style. The selected one is filled with the accent tint and its label is bold. */
@Composable
fun GlassChip(hz: HazeState, selected: Boolean, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val sel = MaterialTheme.colorScheme.primary
    Box(
        modifier.heightIn(min = 40.dp).glass(hz, CircleShape)
            .then(if (selected) Modifier.background(sel.copy(alpha = 0.22f), CircleShape).border(1.5.dp, sel.copy(alpha = 0.7f), CircleShape) else Modifier)
            .tap(onClick).padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A round glass button for the header (menu, back, actions). */
@Composable
fun GlassIconButton(
    hz: HazeState, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
    modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit,
) {
    Box(modifier.size(44.dp).glass(hz).tap(onClick), contentAlignment = Alignment.Center) {
        androidx.compose.material3.Icon(icon, label, tint = tint, modifier = Modifier.size(22.dp))
    }
}

/** A glass pill with an icon and a label (Compose, Send, Reply...). */
@Composable
fun GlassPillButton(
    hz: HazeState, icon: androidx.compose.ui.graphics.vector.ImageVector?, label: String,
    modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit,
) {
    val c = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    Row(
        modifier.heightIn(min = 48.dp).glass(hz).then(if (enabled) Modifier.tap(onClick) else Modifier).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) androidx.compose.material3.Icon(icon, null, tint = c, modifier = Modifier.size(20.dp))
        Text(label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge, color = c)
    }
}

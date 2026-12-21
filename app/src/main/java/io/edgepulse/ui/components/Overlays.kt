package io.edgepulse.ui.components

import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.edgepulse.ui.theme.palette
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Sheets and dialogs are drawn inside the app's own window rather than in separate ones, so they
 * can be real glass: they blur the live screen behind them, the same way the navigation bar does.
 * Anything that wants to appear above the screen registers here and is drawn by [OverlayHost].
 */
@Stable
class OverlayState {
    internal val entries: SnapshotStateList<State<@Composable () -> Unit>> = mutableStateListOf()
    val isShowing: Boolean get() = entries.isNotEmpty()
}

val LocalOverlays = staticCompositionLocalOf<OverlayState> { error("No OverlayHost above this composable") }
val LocalBackdrop = staticCompositionLocalOf<Backdrop> { error("No backdrop above this composable") }

@Composable
fun OverlayHost(state: OverlayState) {
    state.entries.forEach { entry -> key(entry) { entry.value() } }
}

/** Draws [content] above everything else in the window for as long as this call is composed. */
@Composable
private fun Overlay(content: @Composable () -> Unit) {
    val overlays = LocalOverlays.current
    val current = rememberUpdatedState(content)
    DisposableEffect(overlays) {
        overlays.entries.add(current)
        onDispose { overlays.entries.remove(current) }
    }
}

/** False once an overlay has been asked to close and is only finishing its exit. */
private val LocalOverlayActive = compositionLocalOf { true }

/**
 * Keeps an overlay composed while it animates out. [progress] runs 0 to 1 as it appears and
 * back to 0 as it leaves; the item passed to [content] is the last non-null value, so content
 * survives its own exit. While it is leaving it ignores touches and the back gesture, so a
 * second tap cannot act on something that is already closing.
 */
@Composable
private fun <T : Any> AnimatedOverlay(item: T?, content: @Composable (item: T, progress: () -> Float) -> Unit) {
    // A plain holder, not snapshot state: updating it must not cause another recomposition.
    val held = remember { arrayOfNulls<Any>(1) }
    if (item != null) held[0] = item
    val progress = remember { Animatable(0f) }
    var composed by remember { mutableStateOf(false) }
    val active = item != null
    LaunchedEffect(active) {
        if (active) {
            composed = true
            // Let the overlay be composed and measured first, so it animates from its true start.
            withFrameNanos { }
            withFrameNanos { }
            progress.animateTo(1f, Motion.glide())
        } else {
            progress.animateTo(0f, Motion.exit())
            composed = false
        }
    }
    @Suppress("UNCHECKED_CAST")
    val shown = held[0] as T?
    if (composed && shown != null) {
        Overlay {
            CompositionLocalProvider(LocalOverlayActive provides active) {
                Box(Modifier.fillMaxSize()) {
                    content(shown) { progress.value }
                    if (!active) {
                        Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } })
                    }
                }
            }
        }
    }
}

@Composable
private fun Scrim(progress: () -> Float, onDismiss: () -> Unit) {
    val p = palette
    val dismiss by rememberUpdatedState(onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = progress() }
            .background(p.scrim.copy(alpha = 0.74f))
            .pointerInput(Unit) { detectTapGestures { dismiss() } }
            .semantics {
                contentDescription = "Close"
                onClick { dismiss(); true }
            },
    )
}

/**
 * A sheet of glass that rises from the bottom edge. It is dismissed by dragging its handle down,
 * tapping outside it, or going back. Its content scrolls if it is taller than the screen allows.
 */
@Composable
fun <T : Any> GlassSheet(item: T?, onDismiss: () -> Unit, title: String, content: @Composable ColumnScope.(T) -> Unit) {
    AnimatedOverlay(item) { shown, progress ->
        val p = palette
        val backdrop = LocalBackdrop.current
        val scope = rememberCoroutineScope()
        val drag = remember { Animatable(0f) }
        var height by remember { mutableIntStateOf(0) }
        val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.9f
        val active = LocalOverlayActive.current
        val dismiss by rememberUpdatedState(onDismiss)
        BackHandler(enabled = active, onBack = onDismiss)
        // A sheet shown again while it was still leaving must not keep an old drag offset.
        LaunchedEffect(active) { if (active) drag.snapTo(0f) }

        // Pulling down on the content once it is at its top carries the sheet with the finger, the
        // same as pulling its handle; pushing back up returns the sheet before the content scrolls.
        val pull = remember {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (available.y >= 0f || drag.value <= 0f) return Offset.Zero
                    val taken = available.y.coerceAtLeast(-drag.value)
                    scope.launch { drag.snapTo((drag.value + taken).coerceAtLeast(0f)) }
                    return Offset(0f, taken)
                }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (available.y <= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
                    scope.launch { drag.snapTo(drag.value + available.y) }
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (drag.value <= 0f) return Velocity.Zero
                    if (available.y > 900f || drag.value > height * 0.28f) dismiss() else drag.animateTo(0f, Motion.glide())
                    return available
                }
            }
        }

        Box(Modifier.fillMaxSize()) {
            // The dimming lifts as the sheet is dragged away, in step with the finger.
            Scrim({ progress() * (1f - if (height > 0) (drag.value / height).coerceIn(0f, 1f) else 0f) }, onDismiss)
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .onSizeChanged { height = it.height }
                    // Until the sheet has been measured there is nowhere to slide it in from.
                    .graphicsLayer { alpha = if (height == 0) 0f else 1f }
                    .offset { IntOffset(0, ((1f - progress()) * height + drag.value).roundToInt()) }
                    .backdropGlass(backdrop, SheetShape, corner = 32.dp, blur = 26.dp, tint = p.sheetTint, rim = 20.dp)
                    // Swallow taps so they do not fall through to the scrim.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics { paneTitle = title },
            ) {
                // The handle is the drag target, kept separate from the scrolling content below it.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .pointerInput(Unit) {
                            val velocity = VelocityTracker()
                            detectVerticalDragGestures(
                                onDragStart = { velocity.resetTracking() },
                                onVerticalDrag = { change, amount ->
                                    // The handle moves with the sheet, so velocity is built from
                                    // movement deltas, not from positions inside the handle.
                                    velocity.addPointerInputChange(change)
                                    scope.launch { drag.snapTo((drag.value + amount).coerceAtLeast(0f)) }
                                },
                                onDragEnd = {
                                    val flung = velocity.calculateVelocity().y > 900f
                                    if (flung || drag.value > height * 0.28f) dismiss()
                                    else scope.launch { drag.animateTo(0f, Motion.glide()) }
                                },
                                onDragCancel = { scope.launch { drag.animateTo(0f, Motion.glide()) } },
                            )
                        }
                        .semantics {
                            contentDescription = "Close"
                            onClick { dismiss(); true }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(width = 38.dp, height = 5.dp).softClip(HandleShape).background(p.textMuted.copy(alpha = 0.55f)))
                }
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        // Content that arrives late (a summary being computed) grows the sheet smoothly.
                        .animateContentSize(Motion.reflow())
                        // Rows scrolling up dissolve under the handle instead of being cut off.
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, endY = 14.dp.toPx()),
                                size = Size(size.width, 14.dp.toPx()),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                        .nestedScroll(pull)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 6.dp)
                        .padding(horizontal = 22.dp)
                        .padding(bottom = 22.dp)
                        .navigationBarsPadding()
                        .imePadding(),
                ) { content(shown) }
            }
        }
    }
}

private val HandleShape = SquircleShape(1.8.dp)
private val ProgressShape = SquircleShape(2.dp)

/** A centred pane of glass for a decision or a short piece of input. */
@Composable
fun <T : Any> GlassDialog(
    item: T?,
    onDismiss: () -> Unit,
    title: (T) -> String,
    confirm: String,
    onConfirm: (T) -> Unit,
    confirmEnabled: Boolean = true,
    destructive: Boolean = false,
    dismiss: String? = "Cancel",
    /** Dialogs with a text field sit in the upper part of the screen from the start, so they do not jump when the keyboard opens. */
    hasInput: Boolean = false,
    content: @Composable ColumnScope.(T) -> Unit,
) {
    AnimatedOverlay(item) { shown, progress ->
        val p = palette
        val backdrop = LocalBackdrop.current
        val active = LocalOverlayActive.current
        BackHandler(enabled = active, onBack = onDismiss)
        Box(Modifier.fillMaxSize()) {
            // The scrim covers the whole window, including behind the system bars.
            Scrim(progress, onDismiss)
            Box(
                Modifier.fillMaxSize().imePadding().systemBarsPadding(),
                contentAlignment = if (hasInput) Alignment.TopCenter else Alignment.Center,
            ) {
                Column(
                    Modifier
                        .padding(top = if (hasInput) 96.dp else 0.dp)
                        .padding(horizontal = 28.dp, vertical = 16.dp)
                        .widthIn(max = 420.dp)
                        .fillMaxWidth()
                        // Only opacity is animated on the glass itself; scaling it would scale the
                        // view through it out of register with the screen behind.
                        .graphicsLayer { alpha = progress() }
                        .backdropGlass(backdrop, DialogShape, corner = 30.dp, blur = 26.dp, tint = p.sheetTint, rim = 20.dp)
                        .pointerInput(Unit) { detectTapGestures { } }
                        .semantics { paneTitle = title(shown) }
                        .graphicsLayer {
                            val scale = 0.95f + 0.05f * progress()
                            scaleX = scale
                            scaleY = scale
                        }
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                ) {
                    Text(title(shown), style = MaterialTheme.typography.titleLarge, color = p.text)
                    Spacer(Modifier.height(10.dp))
                    content(shown)
                    Spacer(Modifier.height(22.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (dismiss != null) SecondaryButton(dismiss, onDismiss, Modifier.weight(1f))
                        if (destructive) {
                            SecondaryButton(confirm, { onConfirm(shown) }, Modifier.weight(1.45f), enabled = confirmEnabled, color = p.poor)
                        } else {
                            PrimaryButton(confirm, { onConfirm(shown) }, Modifier.weight(1.45f), enabled = confirmEnabled)
                        }
                    }
                }
            }
        }
    }
}

/** One row in a sheet of actions. */
@Composable
fun SheetAction(label: String, icon: ImageVector, onClick: () -> Unit, color: Color = palette.text, enabled: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .pressScale(interaction, 0.985f)
            .graphicsLayer { alpha = if (enabled) 1f else 0.42f }
            .softClip(ControlShape)
            .clickable(interaction, ControlGlow, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

/** The transient message at the bottom of the screen, as a strip of glass. */
@Composable
fun GlassSnackbar(data: SnackbarData) {
    val p = palette
    val backdrop = LocalBackdrop.current
    val action = data.visuals.actionLabel
    Row(
        Modifier
            .padding(horizontal = 14.dp)
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .backdropGlass(backdrop, ControlShape, corner = 15.dp, blur = 20.dp, tint = p.sheetTint, rim = 10.dp)
            .padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(data.visuals.message, style = MaterialTheme.typography.bodyMedium, color = p.text, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
        if (action != null) {
            val interaction = remember { MutableInteractionSource() }
            Text(
                action,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = p.accent,
                modifier = Modifier
                    .pressScale(interaction)
                    .softClip(ChipShape)
                    .clickable(interaction, ChipGlow, role = Role.Button) { data.performAction() }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            )
        } else {
            Spacer(Modifier.width(12.dp))
        }
    }
}

/** An indeterminate progress line: a soft band of light gliding along a glass track. */
@Composable
fun GlassProgress(modifier: Modifier = Modifier) {
    val p = palette
    val transition = rememberInfiniteTransition(label = "progress")
    val position by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart), label = "band")
    Box(
        modifier
            .fillMaxWidth()
            .height(6.dp)
            .softClip(ProgressShape)
            .background(p.surfaceRaised, ProgressShape)
            .drawBehind {
                val band = size.width * 0.42f
                val start = -band + (size.width + band) * position
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent, p.accent.copy(alpha = 0.85f), Color.Transparent), startX = start, endX = start + band),
                    topLeft = Offset(start, 0f), size = Size(band, size.height),
                )
            },
    )
}

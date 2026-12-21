package io.edgepulse.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Shadow
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.edgepulse.ui.theme.NumericStyle
import io.edgepulse.ui.theme.palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

@Immutable
data class NavItem(val label: String, val icon: ImageVector, val selectedIcon: ImageVector, val flagged: Boolean = false)

val NavBarHeight = 68.dp
private val BarShape = SquircleShape(23.dp)

// The bar and the record button are water rather than glass: clear right through, with next to
// no tint and only a trace of softening, just enough for the icons and labels to hold their own. What gives them body is the
// edge, which is deep and bends the page, the way the rim of a drop does.
private val BarBlur = 1.4.dp
private const val BarTint = 0.09f
private val BarRim = 21.dp
private const val BarBend = 1.15f
private val LensShape = SquircleShape(17.dp)
private val BarPadding = 6.dp
private val BarGlow = SoftIndication

/** How much taller the record control grows while a session is running. */
private val RecordGrowth = 24.dp

/**
 * Floating navigation: a bar of glass with a lens that marks the current destination, and beside
 * it the record control, reachable from every screen.
 *
 * The lens tracks [position], the pager's fractional page, so it moves with a swipe between
 * screens. It can also be dragged directly: it follows the finger along the bar and the screen
 * under it is selected on release.
 */
@Composable
fun GlassNavBar(
    backdrop: Backdrop,
    items: List<NavItem>,
    position: () -> Float,
    onSelect: (index: Int, animated: Boolean) -> Unit,
    recording: Boolean,
    recordingLabel: () -> String?,
    onToggleRecording: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = palette
    val haptics = LocalHapticFeedback.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val currentPosition by rememberUpdatedState(position)
    val currentSelect by rememberUpdatedState(onSelect)

    // Aligned to the bottom, so the record control can grow upward without moving the bar.
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
        var innerWidth by remember { mutableIntStateOf(0) }
        // While a finger is dragging the lens, it is placed by `dragged` rather than by the pager.
        // The gesture only writes `target`; one follower animates the lens towards it.
        val dragged = remember { Animatable(0f) }
        var dragging by remember { mutableStateOf(false) }
        var target by remember { mutableFloatStateOf(0f) }
        // True while the lens finishes its glide after release, before the pager takes it back.
        var settle by remember { mutableStateOf(false) }
        var fingerX by remember { mutableFloatStateOf(0f) }
        val lift by animateFloatAsState(if (dragging) 1f else 0f, Motion.quick(), label = "lensLift")
        fun lensPosition(): Float = if (dragging) dragged.value else currentPosition()

        // Which slot the lens is over. Derived, so items recompose only when it changes, not every frame.
        val lensSlot by remember { derivedStateOf { lensPosition().roundToInt() } }

        var seed by remember { mutableFloatStateOf(0f) }
        // How fast the lens is moving, in slots per frame; it stretches with speed, like liquid.
        var speed by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(dragging) {
            if (dragging) {
                dragged.snapTo(seed)
                // The lens chases the finger every frame. Touch events arrive faster than frames,
                // so starting a new animation per event would never let any of them advance.
                var last = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    val dt = ((now - last) / 1_000_000f).coerceIn(1f, 50f)
                    last = now
                    val pull = 1f - exp(-dt / 38f)
                    val next = dragged.value + (target - dragged.value) * pull
                    speed = next - dragged.value
                    dragged.snapTo(next)
                }
            } else {
                speed = 0f
            }
        }
        // The same stretch when the lens is carried by a tab change or a swipe between screens.
        LaunchedEffect(Unit) {
            var last = currentPosition()
            snapshotFlow { currentPosition() }.collectLatest { now ->
                if (!dragging) speed = now - last
                last = now
                delay(48)
                if (!dragging) speed = 0f
            }
        }
        val stretch by animateFloatAsState((abs(speed) * 7f).coerceAtMost(0.18f), Motion.quick(), label = "stretch")

        Box(
            Modifier
                .weight(1f)
                .height(NavBarHeight)
                .backdropGlass(backdrop, BarShape, corner = 23.dp, blur = BarBlur, tint = p.chromeTint.copy(alpha = BarTint), rim = BarRim, bend = BarBend)
                .padding(BarPadding)
                .onSizeChanged { innerWidth = it.width }
                .pointerInput(items.size, rtl) {
                    var x = 0f
                    var over = -1
                    fun slot() = size.width.toFloat() / items.size
                    // Slots run right to left in right-to-left layouts.
                    fun at(px: Float) = ((if (rtl) size.width - px else px) / slot() - 0.5f).coerceIn(0f, items.size - 1f)
                    detectHorizontalDragGestures(
                        onDragStart = { start ->
                            x = start.x
                            fingerX = x
                            over = at(x).roundToInt()
                            target = at(x)
                            settle = false
                            // `dragged` is seeded from where the lens is (see below), so it glides
                            // to the finger instead of jumping there.
                            seed = currentPosition()
                            dragging = true
                        },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            x += amount
                            fingerX = x
                            target = at(x)
                            val now = target.roundToInt()
                            if (now != over) {
                                over = now
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                        onDragEnd = {
                            val chosen = at(x).roundToInt()
                            // The screens glide across to the chosen one while the lens settles
                            // onto its slot; it hands back to the pager once both have arrived.
                            currentSelect(chosen, true)
                            target = chosen.toFloat()
                            settle = true
                        },
                        onDragCancel = {
                            target = currentPosition()
                            settle = true
                        },
                    )
                },
        ) {
            // After release the lens finishes its glide before the pager takes it back.
            LaunchedEffect(settle) {
                if (settle) {
                    snapshotFlow { abs(dragged.value - target) > 0.01f || abs(currentPosition() - target) > 0.01f }.collectLatest { moving ->
                        if (!moving) {
                            dragging = false
                            settle = false
                        }
                    }
                }
            }

            val slotPx = if (items.isEmpty()) 0f else innerWidth.toFloat() / items.size
            // The lens: a brighter piece of glass under the current destination.
            Box(
                Modifier
                    .offset { IntOffset((slotPx * lensPosition()).roundToInt(), 0) }
                    .width(with(LocalDensity.current) { slotPx.toDp() })
                    .fillMaxHeight()
                    .graphicsLayer {
                        // Lifted slightly while held; stretched along its travel and thinned
                        // across it while moving, then springing back to shape.
                        scaleX = 1f + 0.05f * lift + stretch
                        scaleY = 1f + 0.05f * lift - stretch * 0.28f
                    }
                    .softClip(LensShape)
                    .touchRim(LensShape)
                    .background(p.lens)
                    .glassRim(p, LensShape),
            )
            Row(Modifier.fillMaxSize()) {
                items.forEachIndexed { index, item ->
                    val interaction = remember { MutableInteractionSource() }
                    val selected = lensSlot == index
                    // Colour changes as the lens arrives, eased rather than switched.
                    val tint by animateColorAsState(if (selected) p.accent else p.text.copy(alpha = 0.70f), Motion.quick(), label = "navTint")
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .pressScale(interaction, 0.92f)
                            .softClip(LensShape)
                            // No press highlight of its own: the lens is the response here.
                            .clickable(interaction, indication = null, role = Role.Tab) { currentSelect(index, true) }
                            .semantics {
                                this.selected = selected
                                if (item.flagged) stateDescription = "Unsaved changes"
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box {
                            Icon(if (selected) item.selectedIcon else item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(23.dp))
                            if (item.flagged) {
                                Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-2).dp).size(7.dp).softClip(CircleShape).background(p.text, CircleShape))
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            item.label,
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            // One weight in both states, so selecting a tab never changes its width.
                            fontWeight = FontWeight.Medium,
                            color = tint,
                            // The bar is clear, so the label carries its own soft shadow to stay
                            // readable over whatever is passing underneath.
                            style = LocalTextStyle.current.copy(shadow = Shadow(Color.Black.copy(alpha = 0.70f), Offset(0f, 1f), 7f)),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        RecordButton(backdrop, recording, recordingLabel, onToggleRecording)
    }
}

/**
 * The record control. While a session is running it grows upward a little, in place, to make
 * room for the elapsed time above the stop mark; its width and its position on the bar never
 * change. The mark morphs between a dot and a stop square, with a soft halo breathing behind it.
 */
@Composable
private fun RecordButton(backdrop: Backdrop, recording: Boolean, label: () -> String?, onToggle: () -> Unit) {
    val p = palette
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    // 0 is the idle dot, 1 the stop square.
    val morph by animateFloatAsState(if (recording) 1f else 0f, Motion.glide(), label = "mark")
    val height by animateDpAsState(if (recording) NavBarHeight + RecordGrowth else NavBarHeight, Motion.glide(), label = "recordHeight")

    Box(
        Modifier
            .width(NavBarHeight)
            .height(height)
            .backdropGlass(backdrop, BarShape, corner = 23.dp, blur = BarBlur, tint = p.chromeTint.copy(alpha = BarTint), rim = BarRim, bend = BarBend)
            .clickable(interaction, BarGlow, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onToggle()
            }
            .semantics { contentDescription = if (recording) "Stop recording" else "Start recording" },
    ) {
        // The elapsed time sits in the space the control has grown into.
        val text = label()
        // Hold on to the last time shown so the text does not blank out while it fades away.
        val held = remember { arrayOf("") }
        if (text != null) held[0] = text
        Text(
            held[0],
            style = NumericStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
            color = p.text,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp)
                .graphicsLayer {
                    alpha = ((morph - 0.35f) / 0.65f).coerceIn(0f, 1f)
                    translationY = (1f - morph) * 8.dp.toPx()
                },
        )
        // The mark stays where it was: centred in the original, bottom part of the control.
        Box(
            // Only the mark dips when pressed; scaling the glass would shift the view through it.
            Modifier.align(Alignment.BottomCenter).size(NavBarHeight).pressScale(interaction, 0.88f),
            contentAlignment = Alignment.Center,
        ) {
            if (recording || morph > 0f) RecordHalo(morph)
            // The record glyph: a thin ring around a dot, white while idle. While recording the dot
            // becomes a small square and both turn the record colour.
            val ring = lerp(p.text.copy(alpha = 0.82f), p.record, morph)
            val mark = lerp(p.text, p.record, morph)
            Box(Modifier.size(32.dp).drawBehind { drawCircle(ring, radius = size.minDimension / 2f - 1.dp.toPx(), style = Stroke(2.dp.toPx())) })
            Box(
                Modifier
                    .size(20.dp)
                    .graphicsLayer {
                        val scale = 1f - 0.40f * morph
                        scaleX = scale
                        scaleY = scale
                    }
                    .background(mark, SquircleShape((10f - 5.5f * morph).dp)),
            )
        }
    }
}

/**
 * The breathing halo behind the stop mark. It exists only while recording, so its animation does
 * not run for the rest of the app's life, and it animates a layer of its own, so each frame costs
 * a property change rather than a redraw of the button's glass.
 */
@Composable
private fun RecordHalo(strength: Float) {
    val p = palette
    val breathing = rememberInfiniteTransition(label = "halo")
    val breath by breathing.animateFloat(0.25f, 1f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "breath")
    Box(
        Modifier
            .size(40.dp)
            .graphicsLayer {
                alpha = 0.22f * strength * breath
                val s = 0.85f + 0.3f * breath
                scaleX = s
                scaleY = s
            }
            .drawBehind { drawCircle(p.record) },
    )
}

package io.edgepulse.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.CoroutineScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Motion used across the app: quick to start, soft to settle, never bouncy enough to notice. */
object Motion {
    /** For things that follow a finger or respond to a tap. */
    fun <T> quick(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.86f, stiffness = 900f)

    /** For things that travel: the lens, sheets, panes changing size. */
    fun <T> glide(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.78f, stiffness = 400f)

    /**
     * For rows and cards making room for one another. No overshoot and brisk, because glass
     * cards are see-through and should spend as little time as possible crossing each other.
     */
    fun <T> reflow(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = 950f)

    /** For things leaving the screen. */
    fun <T> exit(): FiniteAnimationSpec<T> = tween(180)
}

/**
 * Light that follows the finger. While a finger is on the screen there is a soft bloom under it,
 * and the edge of any glass near it lights up; both move with the finger and fade after it lifts.
 * It is tracked once, at the root, so the light is continuous as the finger crosses from one
 * element to the next.
 */
@Stable
class TouchLight {
    /** Where the finger is, in root coordinates. */
    var position by mutableStateOf(Offset.Unspecified)
        internal set

    /** 0 when no finger is down, rising to 1 while one is. */
    val strength = Animatable(0f)
}

val LocalTouchLight = staticCompositionLocalOf { TouchLight() }

/** Watches every touch on its way down the tree, without consuming anything. */
fun Modifier.trackTouch(light: TouchLight, scope: CoroutineScope): Modifier = pointerInput(light) {
    awaitPointerEventScope {
        var down = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val finger = event.changes.firstOrNull { it.pressed }
            if (finger != null) {
                light.position = finger.position
                if (!down) {
                    down = true
                    scope.launch {
                        // Most of the light is there at once, so even the briefest tap shows it.
                        if (light.strength.value < 0.7f) light.strength.snapTo(0.7f)
                        light.strength.animateTo(1f, tween(120, easing = LinearOutSlowInEasing))
                    }
                }
            } else if (down) {
                down = false
                scope.launch { light.strength.animateTo(0f, tween(520, easing = FastOutSlowInEasing)) }
            }
        }
    }
}

/** The bloom under the finger, drawn above everything. It takes no touches itself. */
@Composable
fun TouchBloom(light: TouchLight, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxSize().drawBehind {
            val strength = light.strength.value
            val at = light.position
            if (strength <= 0f || !at.isSpecified) return@drawBehind
            drawRect(
                Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.19f * strength),
                    0.35f to Color.White.copy(alpha = 0.075f * strength),
                    1f to Color.Transparent,
                    center = at, radius = 118.dp.toPx(),
                ),
            )
        },
    )
}

/**
 * Lights the edge of this element where the finger is near it. The light is a property of the
 * finger's position, not of a tap, so it slides along the rim as the finger moves and passes from
 * one piece of glass to its neighbour.
 *
 * Apply it before the element's own clip. The light changes on every movement of the finger, and
 * drawn outside the clip it leaves the element's cached drawing alone; inside, every element on
 * screen would be redrawn for every touch event, which is felt as lag while scrolling.
 */
@Composable
fun Modifier.touchRim(shape: Shape, width: Dp = 2.4.dp): Modifier {
    val light = LocalTouchLight.current
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return this
        .onGloballyPositioned { placed[0] = it }
        .drawWithCache {
            val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
            val reach = 132.dp.toPx()
            val stroke = Stroke(width.toPx())
            onDrawWithContent {
                drawContent()
                val strength = light.strength.value
                val at = light.position
                if (strength <= 0f || !at.isSpecified) return@onDrawWithContent
                val origin = placed[0]?.takeIf { it.isAttached }?.positionInRoot() ?: return@onDrawWithContent
                val local = at - origin
                // Nothing to draw if the finger is too far from this element to reach its edge.
                if (local.x < -reach || local.y < -reach || local.x > size.width + reach || local.y > size.height + reach) return@onDrawWithContent
                // The stroke is centred on the edge; the clip keeps its inner half.
                clipPath(path) {
                    drawPath(
                        path,
                        Brush.radialGradient(
                            0f to Color.White.copy(alpha = 0.95f * strength),
                            0.5f to Color.White.copy(alpha = 0.30f * strength),
                            1f to Color.Transparent,
                            center = local, radius = reach,
                        ),
                        style = stroke,
                    )
                }
            }
        }
}

/**
 * The response of the element actually being pressed: a faint lift of its whole surface. The
 * light itself comes from [TouchLight]; this only confirms which control has the press.
 */
class LuminousIndication(private val shape: Shape? = null) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(interactionSource)
    override fun equals(other: Any?): Boolean = other is LuminousIndication && other.shape == shape
    override fun hashCode(): Int = shape.hashCode()
}

/** The default response, for elements whose shape is not known here. */
val SoftIndication = LuminousIndication()
val CardGlow = SoftIndication
val ControlGlow = SoftIndication
val ChipGlow = SoftIndication

private class PressNode(private val interactionSource: InteractionSource) : Modifier.Node(), DrawModifierNode {

    private val press = Animatable(0f)
    private var focused = false

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> launch { press.animateTo(1f, tween(90)) }
                    is PressInteraction.Release, is PressInteraction.Cancel -> launch {
                        if (press.value < 0.6f) press.snapTo(0.6f)
                        press.animateTo(0f, tween(380, easing = FastOutSlowInEasing))
                    }
                    is FocusInteraction.Focus -> { focused = true; invalidateDraw() }
                    is FocusInteraction.Unfocus -> { focused = false; invalidateDraw() }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val lift = press.value * 0.055f + if (focused) 0.06f else 0f
        if (lift > 0f) drawRect(Color.White.copy(alpha = lift))
    }
}

/** The surface dips slightly under the finger and springs back. Pair with a clickable sharing [interactionSource]. */
@Composable
fun Modifier.pressScale(interactionSource: InteractionSource, pressed: Float = 0.96f): Modifier {
    val isPressed by interactionSource.collectIsPressedAsState()
    // Quick on the way down; on release it springs back with a little give, like something soft.
    val scale by animateFloatAsState(
        if (isPressed) pressed else 1f,
        if (isPressed) spring(dampingRatio = 0.9f, stiffness = 1400f) else spring(dampingRatio = 0.52f, stiffness = 520f),
        label = "press",
    )
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

package io.edgepulse.ui.components

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import android.graphics.BlurMaskFilter
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.edgepulse.ui.theme.Palette
import io.edgepulse.ui.theme.palette
import kotlin.math.ceil

/** Corner of a pane, and of the controls that sit on one. */
val CardShape: Shape = SquircleShape(24.dp)
val ControlShape: Shape = SquircleShape(15.dp)
val ChipShape: Shape = SquircleShape(9.dp)

/** Corners of sheets (top only) and dialogs. */
val SheetShape: Shape = SquircleShape(CornerSize(32.dp), CornerSize(32.dp), CornerSize(0.dp), CornerSize(0.dp))
val DialogShape: Shape = SquircleShape(30.dp)

/**
 * Light along the rim of a slab of glass. A real edge does not glow evenly: it glints where it
 * faces the light (upper left), picks up a weaker reflection on the opposite corner, and is
 * nearly dark in between. The sweep runs clockwise from three o'clock.
 */
private fun rimLight(p: Palette, centre: Offset, strength: Float = 1f): Brush {
    val glint = p.edgeLight.copy(alpha = p.edgeLight.alpha * strength)
    val echo = p.edgeLight.copy(alpha = p.edgeLight.alpha * 0.45f * strength)
    val dark = p.edgeShade.copy(alpha = p.edgeShade.alpha * strength)
    return Brush.sweepGradient(
        0.00f to dark,
        0.125f to echo,     // lower right
        0.29f to dark,
        0.46f to dark,
        0.625f to glint,    // upper left
        0.79f to dark,
        1.00f to dark,
        center = centre,
    )
}

/**
 * A pane of clear glass resting on the ground: a barely-there even tint, and a hairline of light
 * on its edge that is brightest where it faces the light. Nothing is painted inside it.
 */
@Composable
fun Modifier.glass(p: Palette, shape: Shape = CardShape, lifted: Boolean = false): Modifier = this
    .touchRim(shape)
    .softClip(shape)
    .drawWithCache {
        val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
        val rim = rimLight(p, Offset(size.width / 2f, size.height / 2f))
        // A card being carried is made solid, so what it passes over does not show through it.
        val body = if (lifted) p.surfaceRaised.compositeOver(p.sheet) else p.glass
        onDrawWithContent {
            drawPath(path, body)
            drawContent()
            // A hairline of light on the edge, and nothing else: the pane stays clean and clear.
            // The stroke is centred on the edge and the clip keeps its inner half.
            drawPath(path, rim, style = Stroke(2.dp.toPx()))
        }
    }

/**
 * A control that sits on a pane: a soft fill and nothing more. Small things do not get an edge
 * of their own, or a screen full of them turns into a grid of outlines.
 */
@Composable
fun Modifier.glassControl(p: Palette, shape: Shape = ControlShape): Modifier = this
    .touchRim(shape, width = 2.dp)
    .softClip(shape)
    .background(p.surfaceRaised, shape)

/** The rim glint alone, for surfaces that bring their own fill, such as the accent button. */
fun Modifier.glassRim(p: Palette, shape: Shape, strength: Float = 1f): Modifier = this.drawWithCache {
    val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
    val rim = rimLight(p, Offset(size.width / 2f, size.height / 2f), strength)
    onDrawWithContent {
        drawContent()
        drawPath(path, rim, style = Stroke(2.2.dp.toPx()))
    }
}

/**
 * The ground behind everything: near-black, with a soft grey light from the upper left and a
 * dimmer one from the lower right. It is deliberately quiet; its job is to give the glass a little
 * colour to pick up, not to be looked at.
 */
@Composable
fun Ground(modifier: Modifier = Modifier) {
    val p = palette
    Canvas(modifier.fillMaxSize()) { drawGround(p, size) }
}

/** Paints the ground as it looks on a screen of size [screen], whatever the size of this scope. */
private fun DrawScope.drawGround(p: Palette, screen: Size) {
    drawRect(p.background, size = screen)
    val reach = screen.maxDimension
    fun light(colour: Color, centre: Offset, radius: Float, strength: Float) {
        drawRect(
            Brush.radialGradient(
                0f to colour.copy(alpha = strength),
                0.5f to colour.copy(alpha = strength * 0.38f),
                1f to Color.Transparent,
                center = centre, radius = radius,
            ),
            size = screen,
        )
    }
    light(p.lightTeal, Offset(screen.width * 0.02f, screen.height * 0.04f), reach * 0.66f, 0.12f)
    light(p.lightCyan, Offset(screen.width * 1.02f, screen.height * 0.92f), reach * 0.62f, 0.10f)
}

/**
 * A strip of the ground laid back over an edge of the screen, so content dissolves into it rather
 * than being cut off. At the top it is solid behind the status bar and fades out below it. At the
 * bottom it only quietens the page, up to [strength], so that the floating bar rests on something
 * calm while the page can still be seen through it. [solid] is the part at full strength and
 * [fade] the part over which it falls away.
 *
 * Only this strip is composited separately; doing the same by masking the whole page costs a
 * full-screen buffer on every frame, which is enough to drop frames while scrolling.
 */
@Composable
fun EdgeFade(solid: Dp, fade: Dp, modifier: Modifier = Modifier, bottom: Boolean = false, strength: Float = 1f) {
    val p = palette
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(solid + fade)
            .onGloballyPositioned { placed[0] = it }
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
    ) {
        // Painted exactly as the ground behind it is, so the strip has no visible edge of its own.
        val here = placed[0]?.takeIf { it.isAttached }
        val top = here?.positionInRoot()?.y ?: 0f
        val screen = here?.findRootCoordinates()?.size?.let { Size(it.width.toFloat(), it.height.toFloat()) } ?: size
        translate(0f, -top) { drawGround(p, screen) }
        val full = Color.Black.copy(alpha = strength)
        val edge = solid.toPx() / size.height
        drawRect(
            if (bottom) Brush.verticalGradient(0f to Color.Transparent, 1f - edge to full, 1f to full)
            else Brush.verticalGradient(0f to full, edge to full, 1f to Color.Transparent),
            blendMode = BlendMode.DstIn,
        )
    }
}

/**
 * Lets floating glass show what is behind it. The screen content is recorded into [layer] by
 * [backdropSource]; a [backdropGlass] element then redraws the part underneath itself through
 * its optics. Refraction needs Android 13 and blur Android 12; below that the glass falls back
 * to a plain dark pane.
 */
@Stable
class Backdrop internal constructor(internal val layer: GraphicsLayer) {
    val canBlur: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val canRefract: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
}

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

/** Marks the content that floating glass will show through itself. It must not contain that glass. */
fun Modifier.backdropSource(backdrop: Backdrop): Modifier =
    // Without blur support nothing ever samples the copy, so it is not made.
    if (!backdrop.canBlur) this else drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }

/**
 * The optics of a thick, rounded slab of glass, as a shader over the content behind it.
 *
 * Towards the rim the surface curves away, so light passing through is bent: what you see there
 * is pulled in from further inside, compressed, the way the edge of a lens or a drop of water
 * distorts what is under it. The three colour channels bend by slightly different amounts, which
 * leaves a faint coloured fringe. Away from the rim the glass is flat and nearly clear, and the
 * rim carries only a hairline of light.
 */
private const val LIQUID_GLASS = """
    uniform shader content;
    uniform float2 size;
    uniform float radius;
    uniform float rim;
    uniform float bend;
    uniform float hairline;
    layout(color) uniform half4 tint;

    float slab(float2 p, float2 b, float r) {
        float2 q = abs(p) - b + float2(r);
        return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
    }

    half4 main(float2 xy) {
        float2 hs = size * 0.5;
        float2 p = xy - hs;
        float depth = -slab(p, hs, radius);
        if (depth <= 0.0) { return content.eval(xy); }

        // 1 at the very edge, falling to 0 where the surface becomes flat.
        float t = clamp(1.0 - depth / rim, 0.0, 1.0);

        // Outward direction of the nearest edge.
        float2 g = float2(
            slab(p + float2(1.0, 0.0), hs, radius) - slab(p - float2(1.0, 0.0), hs, radius),
            slab(p + float2(0.0, 1.0), hs, radius) - slab(p - float2(0.0, 1.0), hs, radius));
        float2 n = g / max(length(g), 0.0001);

        // Slope of a quarter-round edge: nearly flat inside, steep at the rim.
        float slope = 1.0 - sqrt(max(1.0 - t * t, 0.0));
        float2 shift = -n * slope * bend;

        half3 c;
        c.r = content.eval(xy + shift * 1.035).r;
        c.g = content.eval(xy + shift).g;
        c.b = content.eval(xy + shift * 0.965).b;
        // Clear glass keeps the colours behind it lively, with only a trace of its own tint.
        float luma = dot(c, half3(0.299, 0.587, 0.114));
        c = mix(half3(luma), c, 1.12);
        c = mix(c, tint.rgb, tint.a);

        // A hairline of light exactly on the rim: bright where it faces the light, fainter
        // opposite, barely there in between.
        float facing = dot(n, normalize(float2(-0.55, -0.83)));
        float hair = smoothstep(0.0, 1.0, clamp(1.0 - depth / hairline, 0.0, 1.0));
        float glint = hair * (0.46 * max(facing, 0.0) + 0.24 * max(-facing, 0.0) + 0.10);
        c += half3(glint);
        return half4(c, 1.0);
    }
"""

/** Holds the shader and the effect built from it, rebuilt only when the glass changes size. */
private class GlassOptics {
    private var shader: Any? = null
    private var key: Any? = null
    private var effect: androidx.compose.ui.graphics.RenderEffect? = null

    fun effect(size: androidx.compose.ui.geometry.Size, radius: Float, rim: Float, bend: Float, hairline: Float, blur: Float, tint: Color): androidx.compose.ui.graphics.RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val wanted = listOf(size, radius, rim, bend, hairline, blur, tint)
        if (wanted == key) return effect
        val runtime = (shader as? RuntimeShader) ?: RuntimeShader(LIQUID_GLASS).also { shader = it }
        runtime.setFloatUniform("size", size.width, size.height)
        runtime.setFloatUniform("radius", radius)
        runtime.setFloatUniform("rim", rim)
        runtime.setFloatUniform("bend", bend)
        runtime.setFloatUniform("hairline", hairline)
        runtime.setColorUniform("tint", tint.toArgb())
        val refract = android.graphics.RenderEffect.createRuntimeShaderEffect(runtime, "content")
        val soften = android.graphics.RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)
        // The content is softened first, then seen through the glass.
        effect = android.graphics.RenderEffect.createChainEffect(refract, soften).asComposeRenderEffect()
        key = wanted
        return effect
    }
}

/**
 * Glass that floats over live content: the navigation bar, sheets, dialogs. What is behind it is
 * softened a little and then seen through the slab, bending at the rim. [corner] is the radius of
 * [shape], which the optics need in order to follow the edge. [rim] is how far in from the edge
 * the surface is curved, and [bend] how strongly that curve displaces what is seen through it.
 */
@Composable
fun Modifier.backdropGlass(
    backdrop: Backdrop,
    shape: Shape,
    corner: Dp,
    blur: Dp = 5.dp,
    tint: Color = palette.chromeTint,
    rim: Dp = 15.dp,
    bend: Float = 0.9f,
): Modifier {
    val p = palette
    val seen = rememberGraphicsLayer()
    val optics = remember { GlassOptics() }
    // Read at draw time rather than held in state, so moving the glass costs one draw, not two,
    // and the position is right even inside a parent that is being scaled.
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val shadow = remember {
        Paint().asFrameworkPaint().apply {
            isAntiAlias = true
            color = Color.Black.copy(alpha = 0.34f).toArgb()
        }
    }
    return this
        .onGloballyPositioned { placed[0] = it }
        .drawWithCache {
            val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
            val framework = path.asAndroidPath()
            val rimBrush = rimLight(p, Offset(size.width / 2f, size.height / 2f))
            shadow.maskFilter = BlurMaskFilter(14.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
            val lift = 5.dp.toPx()
            val pixels = IntSize(ceil(size.width).toInt(), ceil(size.height).toInt())
            onDrawBehind {
                val position = placed[0]?.takeIf { it.isAttached }?.positionInRoot() ?: Offset.Zero
                // A soft shadow lifts the glass off the page. It is drawn only outside the shape,
                // so it never darkens the glass itself.
                clipPath(path, ClipOp.Difference) {
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.save()
                        canvas.nativeCanvas.translate(0f, lift)
                        canvas.nativeCanvas.drawPath(framework, shadow)
                        canvas.nativeCanvas.restore()
                    }
                }
                when {
                    backdrop.canRefract -> {
                        val reach = minOf(rim.toPx(), size.minDimension / 2f)
                        seen.renderEffect = optics.effect(size, corner.toPx().coerceAtMost(size.minDimension / 2f), reach, reach * bend, 1.6.dp.toPx(), blur.toPx(), tint)
                        seen.record(pixels) { translate(-position.x, -position.y) { drawLayer(backdrop.layer) } }
                        clipPath(path) { drawLayer(seen) }
                    }
                    backdrop.canBlur -> {
                        val radius = blur.toPx() * 1.8f
                        seen.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
                        seen.record(pixels) { translate(-position.x, -position.y) { drawLayer(backdrop.layer) } }
                        clipPath(path) { drawLayer(seen) }
                        drawPath(path, tint)
                        drawPath(path, rimBrush, style = Stroke(1.2.dp.toPx()))
                    }
                    else -> {
                        drawPath(path, p.sheet)
                        drawPath(path, rimBrush, style = Stroke(1.2.dp.toPx()))
                    }
                }
            }
        }
        // Floating glass catches the finger's light on its edge too.
        .touchRim(shape)
        .softClip(shape)
}

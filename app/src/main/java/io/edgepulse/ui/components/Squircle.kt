package io.edgepulse.ui.components

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A rectangle with curvature-continuous (G2) corners. An ordinary rounded rectangle joins a
 * straight edge to a circular arc, so curvature jumps from zero to 1/r at the join and the eye
 * reads a faint kink. Here each corner eases into its arc through a pair of cubic curves, so
 * curvature ramps up and back down smoothly, as on a superellipse.
 *
 * [smoothing] runs from 0 (a plain rounded rectangle) to 1; 0.6 matches the corner used by
 * current mobile system UI. The easing needs room along the edge, so a corner whose radius is
 * close to half the side automatically gets less of it.
 */
class SquircleShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
    private val smoothing: Float = DEFAULT_SMOOTHING,
) : CornerBasedShape(topStart, topEnd, bottomEnd, bottomStart) {

    override fun copy(topStart: CornerSize, topEnd: CornerSize, bottomEnd: CornerSize, bottomStart: CornerSize) =
        SquircleShape(topStart, topEnd, bottomEnd, bottomStart, smoothing)

    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        if (topStart + topEnd + bottomEnd + bottomStart == 0f) return Outline.Rectangle(size.toRect())
        val ltr = layoutDirection == LayoutDirection.Ltr
        return Outline.Generic(
            squirclePath(
                size,
                topLeft = if (ltr) topStart else topEnd,
                topRight = if (ltr) topEnd else topStart,
                bottomRight = if (ltr) bottomEnd else bottomStart,
                bottomLeft = if (ltr) bottomStart else bottomEnd,
                smoothing = smoothing,
            ),
        )
    }

    override fun equals(other: Any?): Boolean =
        other is SquircleShape && topStart == other.topStart && topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd && bottomStart == other.bottomStart && smoothing == other.smoothing

    override fun hashCode(): Int =
        31 * (31 * (31 * (31 * topStart.hashCode() + topEnd.hashCode()) + bottomEnd.hashCode()) + bottomStart.hashCode()) + smoothing.hashCode()

    companion object {
        const val DEFAULT_SMOOTHING = 0.6f
    }
}

/**
 * Clips to [shape] cheaply. Clipping to a squircle means clipping to an arbitrary path, which the
 * GPU has to do with a mask for every element on every frame; on a screen of cards and chips that
 * alone drops frames while scrolling. A plain rounded rectangle of the same radius is clipped
 * natively and contains the squircle, differing from it by less than a pixel near each corner.
 * So the clip uses the rounded rectangle, and the visible fill and edge are still drawn with the
 * squircle itself: pass [shape] to `background` and `border` as usual.
 */
fun Modifier.softClip(shape: Shape): Modifier =
    clip(if (shape is SquircleShape) RoundedCornerShape(shape.topStart, shape.topEnd, shape.bottomEnd, shape.bottomStart) else shape)

fun SquircleShape(radius: Dp, smoothing: Float = SquircleShape.DEFAULT_SMOOTHING): SquircleShape {
    val corner = CornerSize(radius)
    return SquircleShape(corner, corner, corner, corner, smoothing)
}

/** Geometry of one smoothed corner. Lengths are measured along the edge from the corner point. */
internal class SquircleCorner(val radius: Float, val p: Float, val a: Float, val b: Float, val c: Float, val d: Float, val arc: Float, val sweep: Float)

/**
 * Splits a corner into cubic, circular arc, cubic. [budget] is the edge length available to this
 * corner; when the smoothed corner would not fit, smoothing is reduced rather than the radius.
 */
internal fun squircleCorner(requestedRadius: Float, requestedSmoothing: Float, budget: Float): SquircleCorner {
    val radius = min(requestedRadius, budget).coerceAtLeast(0f)
    if (radius <= 0f) return SquircleCorner(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
    var smoothing = requestedSmoothing.coerceIn(0f, 1f)
    var p = (1f + smoothing) * radius
    if (p > budget) {
        smoothing = (budget / radius - 1f).coerceIn(0f, 1f)
        p = min(p, budget)
    }
    val sweep = 90f * (1f - smoothing)
    val arc = sin(Math.toRadians(sweep / 2.0)).toFloat() * radius * sqrt(2f)
    val alpha = (90f - sweep) / 2f
    val p3ToP4 = radius * tan(Math.toRadians(alpha / 2.0)).toFloat()
    val beta = 45f * smoothing
    val c = p3ToP4 * cos(Math.toRadians(beta.toDouble())).toFloat()
    val d = c * tan(Math.toRadians(beta.toDouble())).toFloat()
    val b = (p - arc - c - d) / 3f
    return SquircleCorner(radius, p, 2f * b, b, c, d, arc, sweep)
}

internal fun squirclePath(size: Size, topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float, smoothing: Float): Path {
    val w = size.width
    val h = size.height
    val budget = min(w, h) / 2f
    val tr = squircleCorner(topRight, smoothing, budget)
    val br = squircleCorner(bottomRight, smoothing, budget)
    val bl = squircleCorner(bottomLeft, smoothing, budget)
    val tl = squircleCorner(topLeft, smoothing, budget)

    fun circle(cx: Float, cy: Float, r: Float) = Rect(cx - r, cy - r, cx + r, cy + r)

    return Path().apply {
        moveTo(w - tr.p, 0f)
        if (tr.radius > 0f) {
            relativeCubicTo(tr.a, 0f, tr.a + tr.b, 0f, tr.a + tr.b + tr.c, tr.d)
            arcTo(circle(w - tr.radius, tr.radius, tr.radius), -45f - tr.sweep / 2f, tr.sweep, false)
            relativeCubicTo(tr.d, tr.c, tr.d, tr.b + tr.c, tr.d, tr.a + tr.b + tr.c)
        }
        lineTo(w, h - br.p)
        if (br.radius > 0f) {
            relativeCubicTo(0f, br.a, 0f, br.a + br.b, -br.d, br.a + br.b + br.c)
            arcTo(circle(w - br.radius, h - br.radius, br.radius), 45f - br.sweep / 2f, br.sweep, false)
            relativeCubicTo(-br.c, br.d, -(br.b + br.c), br.d, -(br.a + br.b + br.c), br.d)
        }
        lineTo(bl.p, h)
        if (bl.radius > 0f) {
            relativeCubicTo(-bl.a, 0f, -(bl.a + bl.b), 0f, -(bl.a + bl.b + bl.c), -bl.d)
            arcTo(circle(bl.radius, h - bl.radius, bl.radius), 135f - bl.sweep / 2f, bl.sweep, false)
            relativeCubicTo(-bl.d, -bl.c, -bl.d, -(bl.b + bl.c), -bl.d, -(bl.a + bl.b + bl.c))
        }
        lineTo(0f, tl.p)
        if (tl.radius > 0f) {
            relativeCubicTo(0f, -tl.a, 0f, -(tl.a + tl.b), tl.d, -(tl.a + tl.b + tl.c))
            arcTo(circle(tl.radius, tl.radius, tl.radius), 225f - tl.sweep / 2f, tl.sweep, false)
            relativeCubicTo(tl.c, -tl.d, tl.b + tl.c, -tl.d, tl.a + tl.b + tl.c, -tl.d)
        }
        close()
    }
}

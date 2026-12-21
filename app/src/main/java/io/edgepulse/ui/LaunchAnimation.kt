package io.edgepulse.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.PI
import kotlin.math.cos

private val Ink = Color(0xFF05080B)
private val Pulse = Color(0xFF2FD6B5)
private val Dot = Color(0xFFF2F5F8)

/** The pulse line on the launcher icon's 108-unit grid, left to right. */
private val MARK = listOf(29f to 56f, 42f to 56f, 48.5f to 39f, 58f to 71f, 64.5f to 50f, 68f to 56f, 72f to 56f)
private const val MARK_START_X = 29f
private const val MARK_END_X = 72f
private const val BASELINE_Y = 56f
private const val DOT_X = 78.5f
private const val DOT_RADIUS = 3.6f
private const val HEAD_RADIUS = 1.8f

// Timeline in milliseconds. One unhurried motion: the line draws itself, becomes the dot, and
// the dot opens onto the app.
private const val APPEAR_END = 260f        // the point has faded in at the start of the line
private const val TRACE_START = 140f
private const val TRACE_END = 1160f        // the line is drawn and the point has reached the dot's place
private const val LAND_END = 1460f         // it has swelled into the dot
private const val RIPPLE_START = 1500f     // a breath after it settles, the dot begins to open onto the app
private const val TOTAL = 2480f

private fun phase(t: Float, start: Float, end: Float): Float = ((t - start) / (end - start)).coerceIn(0f, 1f)

/**
 * Launch animation built from the app mark, as a single continuous motion. The mark draws itself
 * where it stands: a soft point appears at the start of the pulse line and runs along it at an
 * even pace, easing in and out, leaving the line behind. At the end of the line it carries on to
 * the dot's place and settles there as the white dot, and the dot opens onto the app. A tap skips
 * it, and it is skipped entirely when the system has animations turned off.
 */
@Composable
fun LaunchAnimation(onFinished: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val finished by rememberUpdatedState(onFinished)
    var time by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        if (scale == 0f) {
            finished()
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        while (time < TOTAL) {
            time = (withFrameNanos { it } - start) / 1_000_000f
        }
        finished()
    }

    Canvas(
        modifier
            .fillMaxSize()
            // Drawn into its own buffer, so the opening can be cut out of it with a soft edge.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { finished() }
            .clearAndSetSemantics { },
    ) {
        val t = time
        val unit = min(size.width * 0.62f, 300.dp.toPx()) / 60f
        val origin = Offset(size.width / 2f - 54f * unit, size.height * 0.46f - BASELINE_Y * unit)
        fun at(x: Float, y: Float) = Offset(origin.x + x * unit, origin.y + y * unit)
        val dotCentre = at(DOT_X, BASELINE_Y)

        // The ripple is a circular opening in the backdrop, centred on the dot, that grows until
        // the whole app is uncovered. Its edge is feathered, so the app comes into view through
        // a soft boundary rather than a hard line, and the mark dissolves as the edge passes it.
        val ripple = phase(t, RIPPLE_START, TOTAL)
        val farthest = maxOf(
            (dotCentre - Offset.Zero).getDistance(),
            (dotCentre - Offset(size.width, 0f)).getDistance(),
            (dotCentre - Offset(0f, size.height)).getDistance(),
            (dotCentre - Offset(size.width, size.height)).getDistance(),
        )
        // Starts gently out of the resting dot and slows evenly to the corners.
        val eased = ripple * ripple * ripple * (ripple * (ripple * 6f - 15f) + 10f)
        val opening = eased * (farthest + 2f * unit)
        // The feather widens as the opening grows: tight around the dot, broad by the corners.
        val feather = (3f + 46f * eased) * unit

        run {
            drawRect(Ink)

            // The whole route of the point: along the mark, then on to where the dot sits.
            val line = Path().apply {
                val first = at(MARK[0].first, MARK[0].second)
                moveTo(first.x, first.y)
                for ((x, y) in MARK.drop(1)) {
                    val p = at(x, y)
                    lineTo(p.x, p.y)
                }
            }
            val measure = PathMeasure().apply { setPath(line, false) }
            val lineLength = measure.length
            val lineEnd = at(MARK_END_X, BASELINE_Y)
            val hop = (dotCentre - lineEnd).getDistance()

            // Measured along the line itself, not across the screen, so the point keeps one pace
            // up and down the peaks instead of whipping through them. It eases in and out.
            val trace = phase(t, TRACE_START, TRACE_END)
            val travelled = (0.5f - 0.5f * cos(trace * PI.toFloat())) * (lineLength + hop)
            val drawn = min(travelled, lineLength)
            val head = if (travelled <= lineLength) measure.getPosition(drawn) else lineEnd + (dotCentre - lineEnd) * ((travelled - lineLength) / hop)

            if (drawn > 0f) {
                val soFar = Path().also { measure.getSegment(0f, drawn, it, true) }
                fun round(width: Float) = Stroke(width * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawPath(soFar, Pulse.copy(alpha = 0.05f), style = round(15f))
                drawPath(soFar, Pulse.copy(alpha = 0.09f), style = round(9.5f))
                drawPath(soFar, Pulse, style = round(5f))
            }

            // The point itself: it fades in where the line begins, glows softly while it runs,
            // and at the end swells gently into the dot as its glow dies away.
            val appear = phase(t, 0f, APPEAR_END)
            val land = phase(t, TRACE_END, LAND_END)
            val swell = 1f - (1f - land).pow(3)
            val radius = (HEAD_RADIUS + (DOT_RADIUS - HEAD_RADIUS) * swell) * unit * (0.6f + 0.4f * appear)
            val halo = appear * (1f - land)
            drawCircle(Pulse.copy(alpha = 0.08f * halo), 12f * unit, head)
            drawCircle(Pulse.copy(alpha = 0.20f * halo), 6.5f * unit, head)
            drawCircle(Dot.copy(alpha = appear), radius, head)
        }

        if (ripple > 0f) {
            // Cut the opening out of everything drawn so far.
            val outer = opening + feather
            drawCircle(
                Brush.radialGradient(
                    0f to Color.Black,
                    opening / outer to Color.Black,
                    (opening + feather * 0.5f) / outer to Color.Black.copy(alpha = 0.42f),
                    1f to Color.Transparent,
                    center = dotCentre, radius = outer,
                ),
                outer, dotCentre, blendMode = BlendMode.DstOut,
            )
            // What is left of the dot: a ring of light riding the edge, thinning out as it spreads.
            val fade = (1f - ripple).pow(1.8f)
            val edge = opening + feather * 0.5f
            drawCircle(Dot.copy(alpha = 0.10f * fade), edge, dotCentre, style = Stroke(feather * 0.9f))
            drawCircle(Dot.copy(alpha = 0.34f * fade), edge, dotCentre, style = Stroke((1.5f - 1.0f * ripple) * unit))
        }
    }
}

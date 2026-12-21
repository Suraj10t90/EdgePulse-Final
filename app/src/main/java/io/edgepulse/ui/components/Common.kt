package io.edgepulse.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.edgepulse.ui.theme.palette

/** The standard container: a pane of glass. A pane that can be tapped dips slightly when pressed. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    padding: Dp = 18.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = palette
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier
            .then(if (onClick != null) Modifier.pressScale(interaction, 0.985f) else Modifier)
            .glass(p)
            .then(if (onClick != null) Modifier.clickable(interaction, CardGlow, onClick = onClick) else Modifier)
            .padding(padding),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            color = palette.textMuted,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier, trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.headlineMedium, color = palette.text, modifier = Modifier.weight(1f))
        trailing?.invoke(this)
    }
}

/**
 * A glass button holding one icon, for actions in a screen's title row. [description] is spoken
 * for the whole button, so its full size is the touch target a screen reader reports.
 */
@Composable
fun GlassIconButton(onClick: () -> Unit, description: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val p = palette
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(46.dp)
            .pressScale(interaction, 0.92f)
            .glass(p, ControlShape)
            .clickable(interaction, ControlGlow, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * A single-choice chip. Unselected, it is a soft fill with no edge, so a row of them reads as one
 * quiet group. Selection is shown by fill and an edge, never by colour alone. The label keeps
 * one weight in both states, so selecting a chip never changes its width or nudges its
 * neighbours. [compact] trims the side padding for chips that share a row equally.
 */
@Composable
fun Choice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    val p = palette
    val interaction = remember { MutableInteractionSource() }
    val fill by animateColorAsState(if (selected) p.accent.copy(alpha = 0.16f) else p.surfaceRaised, Motion.quick(), label = "choice")
    val edge by animateColorAsState(if (selected) p.accent.copy(alpha = 0.62f) else Color.Transparent, Motion.quick(), label = "choiceEdge")
    val ink by animateColorAsState(if (selected) p.text else p.textMuted, Motion.quick(), label = "choiceInk")
    Box(
        modifier
            .heightIn(min = 44.dp)
            .pressScale(interaction, 0.95f)
            .touchRim(ControlShape, width = 2.dp)
            .softClip(ControlShape)
            .background(fill, ControlShape)
            .border(1.dp, edge, ControlShape)
            .selectable(selected, interaction, ControlGlow, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = if (compact) 2.dp else 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = ink, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}

@Composable
fun Tag(text: String, modifier: Modifier = Modifier, color: Color = palette.textMuted) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = color,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = modifier
            .softClip(ChipShape)
            .background(palette.surfaceRaised, ChipShape)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier, size: Dp = 8.dp) {
    Box(
        modifier
            .size(size)
            .softClip(CircleShape)
            .background(color, CircleShape),
    )
}

/** Shared behaviour for buttons: a soft dip under the finger, and a dimmed look when unavailable. */
@Composable
private fun ButtonSurface(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier,
    surface: Modifier,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val dim by animateFloatAsState(if (enabled) 1f else 0.5f, Motion.quick(), label = "enabled")
    Box(
        modifier
            .heightIn(min = 50.dp)
            .pressScale(interaction)
            .graphicsLayer { alpha = dim }
            .then(surface)
            .clickable(interaction, ControlGlow, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * The main action on a pane: the one light surface among dark ones, so it leads by contrast
 * rather than by colour. When unavailable it falls back to the look of an ordinary control.
 */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val p = palette
    val fill by animateColorAsState(if (enabled) p.accent else p.surfaceRaised, Motion.quick(), label = "primaryFill")
    val ink by animateColorAsState(if (enabled) p.onAccent else p.textMuted, Motion.quick(), label = "primaryInk")
    ButtonSurface(onClick, enabled, modifier, Modifier.touchRim(ControlShape, width = 2.dp).softClip(ControlShape).background(fill, ControlShape)) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = ink, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = palette.text,
) {
    val p = palette
    ButtonSurface(onClick, enabled, modifier, Modifier.glassControl(p)) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = color, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A small secondary action, such as clearing a log. */
@Composable
fun TextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = palette.textMuted) {
    val interaction = remember { MutableInteractionSource() }
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = color,
        modifier = modifier
            .pressScale(interaction)
            .glassControl(palette, ChipShape)
            .clickable(interaction, ChipGlow, role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = 40.dp)
            .wrapContentHeight()
            .padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

/**
 * A text field set into the glass: no underline, and a soft edge while it has focus.
 *
 * When it takes focus by itself ([autoFocus]) the cursor is put at the end of the text, where
 * editing a name starts. [reserveError] keeps a line free for the error text, so the layout does
 * not jump when a message appears. A field that does not apply right now can be [enabled] = false:
 * it stays in place, dimmed, rather than disappearing and reflowing its neighbours.
 */
@Composable
fun Field(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
    autoFocus: Boolean = false,
    reserveError: Boolean = false,
    enabled: Boolean = true,
) {
    val p = palette
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val focus = remember { FocusRequester() }
    // The field's own copy of the text carries the cursor position; the caller only sees the text.
    var state by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (state.text != value) state = TextFieldValue(value, TextRange(value.length))
    if (autoFocus) {
        LaunchedEffect(Unit) {
            // Wait for the field to be laid out (it may be inside something animating in).
            withFrameNanos { }
            runCatching { focus.requestFocus() }
        }
    }
    val edge by animateColorAsState(
        when {
            error != null -> p.poor
            focused -> p.text.copy(alpha = 0.42f)
            else -> Color.Transparent
        },
        Motion.quick(), label = "fieldEdge",
    )
    val dim by animateFloatAsState(if (enabled) 1f else 0.38f, Motion.quick(), label = "fieldEnabled")
    Column(modifier.graphicsLayer { alpha = dim }) {
        TextField(
            value = state,
            onValueChange = {
                state = it
                if (it.text != value) onValueChange(it.text)
            },
            enabled = enabled,
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            isError = error != null,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, autoCorrectEnabled = false),
            visualTransformation = visualTransformation,
            trailingIcon = trailing,
            interactionSource = interaction,
            shape = ControlShape,
            // One height whether or not it holds a value, so typing never shifts the layout
            // and a button beside it can match it exactly.
            modifier = Modifier.fillMaxWidth().height(FieldHeight).focusRequester(focus).border(1.dp, edge, ControlShape),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = p.surfaceRaised,
                unfocusedContainerColor = p.surfaceRaised,
                errorContainerColor = p.surfaceRaised,
                disabledContainerColor = p.surfaceRaised,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                errorIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                focusedLabelColor = p.textMuted,
                unfocusedLabelColor = p.textMuted,
                disabledLabelColor = p.textMuted,
                errorLabelColor = p.poor,
                focusedTextColor = p.text,
                unfocusedTextColor = p.text,
                disabledTextColor = p.text,
                errorTextColor = p.text,
                cursorColor = p.text,
                selectionColors = TextSelectionColors(handleColor = p.text, backgroundColor = p.text.copy(alpha = 0.28f)),
            ),
        )
        if (error != null || reserveError) {
            Text(
                error.orEmpty(), style = MaterialTheme.typography.bodySmall, color = p.poor, maxLines = 1,
                modifier = Modifier.padding(start = 14.dp, top = 4.dp),
            )
        }
    }
}

/** A switch drawn with the same continuous corners as everything else. */
@Composable
fun GlassSwitch(checked: Boolean, modifier: Modifier = Modifier) {
    val p = palette
    val track by animateColorAsState(if (checked) p.accent else Color.White.copy(alpha = 0.14f), Motion.quick(), label = "track")
    val offset by animateDpAsState(if (checked) 22.dp else 0.dp, Motion.glide(), label = "thumb")
    val thumb by animateColorAsState(if (checked) p.onAccent else Color(0xFFC9CED3), Motion.quick(), label = "thumbColour")
    Box(
        modifier
            .size(width = 54.dp, height = 32.dp)
            .softClip(SwitchTrackShape)
            .background(track, SwitchTrackShape)
            .border(1.dp, if (checked) Color.White.copy(alpha = 0.35f) else p.outline, SwitchTrackShape)
            .padding(3.dp),
    ) {
        Box(
            Modifier
                // Moved as a layer property, so the thumb glides without any re-layout.
                .graphicsLayer { translationX = offset.toPx() }
                .size(26.dp)
                .softClip(SwitchThumbShape)
                .background(thumb, SwitchThumbShape)
                .border(1.dp, Color.Black.copy(alpha = 0.10f), SwitchThumbShape),
        )
    }
}

private val SwitchTrackShape = SquircleShape(10.dp)
private val SwitchThumbShape = SquircleShape(8.dp)
private val CheckShape = SquircleShape(7.5.dp)

@Composable
fun GlassCheckbox(checked: Boolean, modifier: Modifier = Modifier) {
    val p = palette
    val fill by animateColorAsState(if (checked) p.accent else p.surfaceRaised, Motion.quick(), label = "check")
    val mark by animateFloatAsState(if (checked) 1f else 0f, Motion.quick(), label = "mark")
    Box(
        modifier
            .size(24.dp)
            .softClip(CheckShape)
            .background(fill, CheckShape)
            .border(1.dp, if (checked) Color.White.copy(alpha = 0.35f) else p.textMuted.copy(alpha = 0.7f), CheckShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.Check, contentDescription = null, tint = p.onAccent,
            modifier = Modifier.size(17.dp).graphicsLayer { alpha = mark; scaleX = 0.6f + 0.4f * mark; scaleY = 0.6f + 0.4f * mark },
        )
    }
}

/**
 * A labelled switch row whose whole width is the touch target. The switch moves the instant it
 * is tapped; it does not wait for the new value to be saved and read back.
 */
@Composable
fun SwitchRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, subtitle: String? = null) {
    var shown by remember(checked) { mutableStateOf(checked) }
    Row(
        modifier
            .fillMaxWidth()
            .softClip(ControlShape)
            .toggleable(shown, role = Role.Switch) {
                shown = it
                onCheckedChange(it)
            }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 14.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = palette.text)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
        }
        GlassSwitch(shown)
    }
}

/**
 * Line chart of recent values, drawn as a smooth curve rather than straight segments. The curve
 * passes through every reading and never swings above or below the two readings it joins, so it
 * cannot suggest a value that was not measured. Gaps (nulls) break the line rather than being
 * bridged, so a missing reading is visible as missing.
 */
@Composable
fun Sparkline(values: List<Double?>, color: Color, modifier: Modifier = Modifier, fill: Boolean = true, strokeWidth: Dp = 1.5.dp) {
    Canvas(modifier) {
        val present = values.filterNotNull()
        if (present.size < 2 || values.size < 2) return@Canvas
        val min = present.min()
        val max = present.max()
        val span = (max - min).takeIf { it > 1e-9 } ?: 1.0
        val inset = strokeWidth.toPx()
        val h = size.height - 2 * inset
        val step = size.width / (values.size - 1)
        fun y(v: Double) = if (max - min <= 1e-9) size.height / 2 else inset + h - ((v - min) / span).toFloat() * h

        // Split into runs of consecutive readings.
        val runs = ArrayList<List<Offset>>()
        var run = ArrayList<Offset>()
        values.forEachIndexed { i, v ->
            if (v == null) {
                if (run.isNotEmpty()) runs += run
                run = ArrayList()
            } else {
                run += Offset(i * step, y(v))
            }
        }
        if (run.isNotEmpty()) runs += run

        val line = Path()
        val area = Path()
        for (points in runs) {
            if (points.size == 1) continue
            line.moveTo(points[0].x, points[0].y)
            area.moveTo(points[0].x, points[0].y)
            for (i in 0 until points.size - 1) {
                val p0 = points[maxOf(i - 1, 0)]
                val p1 = points[i]
                val p2 = points[i + 1]
                val p3 = points[minOf(i + 2, points.size - 1)]
                // Catmull-Rom tangents, with each control point held between its two ends
                // vertically so the curve cannot overshoot either reading.
                val low = minOf(p1.y, p2.y)
                val high = maxOf(p1.y, p2.y)
                val c1 = Offset(p1.x + (p2.x - p0.x) / 6f, (p1.y + (p2.y - p0.y) / 6f).coerceIn(low, high))
                val c2 = Offset(p2.x - (p3.x - p1.x) / 6f, (p2.y - (p3.y - p1.y) / 6f).coerceIn(low, high))
                line.cubicTo(c1.x, c1.y, c2.x, c2.y, p2.x, p2.y)
                area.cubicTo(c1.x, c1.y, c2.x, c2.y, p2.x, p2.y)
            }
            if (fill) {
                area.lineTo(points.last().x, size.height)
                area.lineTo(points.first().x, size.height)
                area.close()
            }
        }
        if (fill) {
            drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.20f), color.copy(alpha = 0f))))
        }
        drawPath(line, color, style = Stroke(width = inset, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val lastIndex = values.indexOfLast { it != null }
        if (lastIndex >= 0) drawCircle(color, radius = inset * 1.6f, center = Offset(lastIndex * step, y(values[lastIndex]!!)))
    }
}

/** A bare icon with a full-size touch target, for secondary actions inside a pane. */
@Composable
fun IconAction(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = palette.textMuted) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(48.dp)
            .pressScale(interaction, 0.88f)
            .softClip(ControlShape)
            .clickable(interaction, ControlGlow, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
    }
}

/** A hairline that separates groups inside a pane or sheet. */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(palette.outline))
}

/**
 * Content that opens and closes in place, pushing what is below it smoothly instead of jumping.
 * The size change is eased without any bounce, because an overshoot here makes everything below
 * wobble; the content fades in once there is room for it.
 */
@Composable
fun ColumnScope.Reveal(visible: Boolean, content: @Composable ColumnScope.() -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(280, easing = FastOutSlowInEasing)) + fadeIn(tween(200, delayMillis = 70)),
        exit = shrinkVertically(tween(230, easing = FastOutSlowInEasing)) + fadeOut(tween(110)),
    ) { Column(content = content) }
}

/** Height of a text field, for a button that sits beside one and must line up with it. */
val FieldHeight = 58.dp

package io.edgepulse.ui.screens

import androidx.compose.foundation.border
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.edgepulse.data.AppSettings
import io.edgepulse.model.Metric
import io.edgepulse.model.Sample
import io.edgepulse.model.Transport
import io.edgepulse.recording.RecordingState
import io.edgepulse.telemetry.LinkCollector
import io.edgepulse.ui.Format
import io.edgepulse.ui.LocalBottomInset
import io.edgepulse.ui.LocalTopInset
import io.edgepulse.ui.MainViewModel
import io.edgepulse.ui.PermissionState
import io.edgepulse.ui.Tab
import io.edgepulse.ui.components.*
import io.edgepulse.ui.theme.NumericStyle
import io.edgepulse.ui.theme.ValueStyle
import io.edgepulse.ui.theme.ValueStyleLarge
import io.edgepulse.ui.theme.palette
import kotlinx.coroutines.delay

private const val KEY_PREFIX = "metric:"

@Composable
fun LiveScreen(vm: MainViewModel, settings: AppSettings, permissions: PermissionState, requestPermissions: () -> Unit) {
    val latest by vm.latest.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val recording by vm.recording.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current

    // A local copy of the order lets cards move instantly while dragging; it is saved on drop.
    var order by remember(settings.dashboard) { mutableStateOf(settings.dashboard) }
    var detail by remember { mutableStateOf<Metric?>(null) }

    val grid = rememberLazyGridState()
    val reorder = rememberGridReorderState(
        grid = grid,
        isReorderable = { it is String && it.startsWith(KEY_PREFIX) },
        onMove = { from, to ->
            val list = order.toMutableList()
            val a = list.indexOfFirst { KEY_PREFIX + it.key == from }
            val b = list.indexOfFirst { KEY_PREFIX + it.key == to }
            if (a >= 0 && b >= 0) {
                list.add(b, list.removeAt(a))
                order = list
            }
        },
        onStart = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
        onEnd = { vm.setMetricOrder(order.map { it.key }) },
    )

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 156.dp),
        state = grid,
        modifier = Modifier.fillMaxSize().reorderContainer(reorder),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp + LocalTopInset.current, bottom = 24.dp + LocalBottomInset.current),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Every row is animated, so when the recording card arrives or leaves, the rows below
        // move aside together instead of some jumping and some sliding.
        item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.animateItem(fadeInSpec = tween(200, delayMillis = 110), fadeOutSpec = tween(70), placementSpec = Motion.reflow())) { Header(latest) }
        }
        recording?.let { active ->
            item(key = "recording", span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.animateItem(fadeInSpec = tween(200, delayMillis = 110), fadeOutSpec = tween(70), placementSpec = Motion.reflow())) { RecordingPanel(active, onStop = vm::toggleRecording) }
            }
        }
        if (!permissions.radioComplete) {
            item(key = "permissions", span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.animateItem(fadeInSpec = tween(200, delayMillis = 110), fadeOutSpec = tween(70), placementSpec = Motion.reflow())) { PermissionPanel(permissions, requestPermissions) }
            }
        }
        item(key = "link", span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.animateItem(fadeInSpec = tween(200, delayMillis = 110), fadeOutSpec = tween(70), placementSpec = Motion.reflow())) { LinkPanel(latest, settings) }
        }

        if (order.isEmpty()) {
            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                Panel(Modifier.fillMaxWidth().animateItem(placementSpec = Motion.reflow()), onClick = { vm.tab = Tab.SETTINGS }) {
                    Text("No metrics selected", style = MaterialTheme.typography.titleMedium, color = palette.text)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Choose what to show under Settings › Metrics.",
                        style = MaterialTheme.typography.bodyMedium, color = palette.textMuted,
                    )
                }
            }
        } else {
            item(key = "hint", span = { GridItemSpan(maxLineSpan) }) {
                SectionTitle("Metrics", Modifier.animateItem(placementSpec = Motion.reflow())) {
                    Text("Hold and drag to reorder", style = MaterialTheme.typography.labelMedium, color = palette.textMuted)
                }
            }
        }
        items(order, key = { KEY_PREFIX + it.key }) { metric ->
            ReorderableItem(reorder, KEY_PREFIX + metric.key) { dragging ->
                MetricCard(
                    metric = metric,
                    sample = latest,
                    history = history,
                    dragging = dragging,
                    onClick = {
                        // A long press that lifted the card must not also count as a tap when released.
                        if (reorder.draggingKey == null && System.currentTimeMillis() - reorder.lastDragEndedAt > 350) detail = metric
                    },
                )
            }
        }
    }

    GlassSheet(detail, onDismiss = { detail = null }, title = "Metric details") { metric ->
        MetricDetail(metric, latest, history, onHide = {
            vm.hideMetric(metric)
            detail = null
        })
    }
}

@Composable
private fun Header(sample: Sample?) {
    val p = palette
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("EdgePulse", style = MaterialTheme.typography.headlineMedium, color = p.text, modifier = Modifier.weight(1f))
        val (color, label) = when {
            sample == null -> p.textMuted to "Starting"
            sample.transport == Transport.NONE -> p.poor to "Offline"
            !sample.internetValidated -> p.fair to "No internet"
            else -> p.good to "Online"
        }
        Row(
            Modifier
                .height(46.dp)
                .glass(p, ControlShape)
                .padding(horizontal = 14.dp)
                .semantics(mergeDescendants = true) { contentDescription = "Connection status: $label" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(color)
            Spacer(Modifier.width(7.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = p.text)
        }
    }
}

/** Shown only while a session is running; starting one is done from the record control in the bar. */
@Composable
private fun RecordingPanel(recording: RecordingState, onStop: () -> Unit) {
    val p = palette
    val elapsed by produceState(0L, recording.startedAt) {
        while (true) {
            value = System.currentTimeMillis() - recording.startedAt
            delay(500)
        }
    }
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(p.record, size = 10.dp)
                    Spacer(Modifier.width(9.dp))
                    Text("Recording", style = MaterialTheme.typography.titleMedium, color = p.text)
                    Spacer(Modifier.width(10.dp))
                    Text(Format.elapsed(elapsed), style = NumericStyle.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp), color = p.text)
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    "${Format.samples(recording.samples)} saved",
                    style = MaterialTheme.typography.bodySmall, color = p.textMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            SecondaryButton("Stop", onStop, color = p.poor)
        }
    }
}

@Composable
private fun PermissionPanel(permissions: PermissionState, onRequest: () -> Unit) {
    val p = palette
    Panel(Modifier.fillMaxWidth()) {
        Text("Cellular readings are limited", style = MaterialTheme.typography.titleMedium, color = p.text)
        Spacer(Modifier.height(4.dp))
        val missing = buildList {
            if (!permissions.location) add("Location lets Android report the serving cell, band and Wi-Fi name.")
            if (!permissions.phone) add("Phone state lets it report the network type (LTE, 5G).")
        }
        Text(
            missing.joinToString(" ") + " EdgePulse never reads your position.",
            style = MaterialTheme.typography.bodyMedium, color = p.textMuted,
        )
        Spacer(Modifier.height(12.dp))
        PrimaryButton("Grant access", onRequest)
    }
}

@Composable
private fun LinkPanel(sample: Sample?, settings: AppSettings) {
    val p = palette
    Panel(Modifier.fillMaxWidth()) {
        if (sample == null) {
            Text("Waiting for the first reading…", style = MaterialTheme.typography.bodyMedium, color = p.textMuted)
            return@Panel
        }
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    sample.networkName ?: sample.transport.label,
                    style = MaterialTheme.typography.titleLarge, color = p.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    sample.ipAddress ?: "No address",
                    style = NumericStyle, color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when (sample.transport) {
                    Transport.WIFI -> {
                        Tag(sample.wifiStandard ?: "Wi-Fi", color = p.text)
                        LinkCollector.wifiBand(sample.wifiFrequencyMhz)?.let { Tag(it) }
                    }
                    Transport.CELLULAR -> {
                        Tag(sample.rat ?: "Cellular", color = p.text)
                        sample.band?.let { Tag(it) }
                    }
                    else -> Tag(sample.transport.label, color = if (sample.transport == Transport.NONE) p.poor else p.text)
                }
            }
        }
        val cell = cellLine(sample)
        val wifi = wifiLine(sample)
        val lines = when (sample.transport) {
            Transport.WIFI -> listOfNotNull(wifi, cell?.let { "Cellular: $it" })
            Transport.CELLULAR -> listOfNotNull(cell)
            else -> listOfNotNull(cell?.let { "Cellular: $it" })
        }
        Spacer(Modifier.height(14.dp))
        Hairline()
        Spacer(Modifier.height(12.dp))
        lines.forEach {
            Text(it, style = NumericStyle, color = p.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(
            "Sampling every ${Format.interval(settings.intervalMs)}, probing ${settings.probe.targetLabel}",
            style = NumericStyle, color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun cellLine(s: Sample): String? {
    if (s.cellTech == null && s.operator == null) return null
    return listOfNotNull(
        s.operator,
        when (s.nrMode) {
            "SA" -> "5G SA"
            "NSA" -> "5G NSA"
            else -> s.cellTech
        },
        s.band,
        s.pci?.let { "PCI $it" },
        s.tac?.let { "TAC $it" },
        s.arfcn?.let { "ARFCN $it" },
    ).joinToString(" · ") { it.replace(' ', NBSP) }.ifEmpty { null }
}

/** Keeps a label and its value together when a line wraps. */
private const val NBSP = '\u00A0'

private fun wifiLine(s: Sample): String? = listOfNotNull(
    s.wifiFrequencyMhz?.let { "${it.toInt()} MHz" },
    s.wifiTxLinkMbps?.let { "${it.toInt()} Mbps link" },
    s.wifiRssi?.let { "${it.toInt()} dBm" },
).joinToString(" · ") { it.replace(' ', NBSP) }.ifEmpty { null }

@Composable
private fun MetricCard(metric: Metric, sample: Sample?, history: List<Sample>, dragging: Boolean, onClick: () -> Unit) {
    val p = palette
    val text = sample?.let(metric::display)
    val quality = sample?.let(metric::quality)
    val series = remember(history, metric) { if (metric.isNumeric) history.map(metric::value) else emptyList() }
    val description = "${metric.label}: ${text?.let { "$it ${metric.unit}" } ?: "unavailable"}"

    val interaction = remember { MutableInteractionSource() }
    Column(
        Modifier
            .fillMaxWidth()
            // Grows with the system font size, so larger text never crowds out the chart.
            .height(120.dp * LocalDensity.current.fontScale.coerceAtLeast(1f))
            .pressScale(interaction, 0.97f)
            .glass(p, CardShape, lifted = dragging)
            .then(if (dragging) Modifier.border(1.5.dp, p.accent, CardShape) else Modifier)
            .clickable(interaction, CardGlow, onClickLabel = "Show details", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                metric.label,
                style = MaterialTheme.typography.labelMedium, color = p.textMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (quality != null) StatusDot(p.quality(quality), size = 7.dp)
        }
        Spacer(Modifier.height(4.dp))
        if (text == null) {
            Text("—", style = ValueStyle, color = p.textMuted)
        } else if (metric.isNumeric) {
            Row(verticalAlignment = Alignment.Bottom) {
                // A long reading ("8.3 / 10.9") is set a size down, so its unit is never pushed off the card.
                val value = if (text.length > 6) ValueStyle.copy(fontSize = 19.sp) else ValueStyle
                Text(
                    text, style = value, color = p.text, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.alignByBaseline().weight(1f, fill = false),
                )
                if (metric.unit.isNotEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        metric.unit, style = MaterialTheme.typography.labelMedium, color = p.textMuted,
                        maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline(),
                    )
                }
            }
        } else {
            Text(
                text, style = MaterialTheme.typography.bodyMedium.merge(NumericStyle), color = p.text,
                maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        }
        if (metric.isNumeric) {
            Spacer(Modifier.weight(1f))
            Sparkline(series, p.quality(quality), Modifier.fillMaxWidth().height(30.dp))
        }
    }
}

@Composable
private fun MetricDetail(metric: Metric, sample: Sample?, history: List<Sample>, onHide: () -> Unit) {
    val p = palette
    val series = remember(history, metric) { if (metric.isNumeric) history.map(metric::value) else emptyList() }
    val present = series.filterNotNull()
    Column(Modifier.fillMaxWidth()) {
        Text(metric.group.label, style = MaterialTheme.typography.titleSmall, color = p.textMuted)
        Spacer(Modifier.height(2.dp))
        Text(metric.label, style = MaterialTheme.typography.titleLarge, color = p.text)
        Spacer(Modifier.height(12.dp))
        val text = sample?.let(metric::display)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text ?: "—",
                style = if (metric.isNumeric) ValueStyleLarge else ValueStyle,
                color = if (text == null) p.textMuted else p.text,
                modifier = Modifier.alignByBaseline().weight(1f, fill = false),
            )
            if (text != null && metric.unit.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Text(metric.unit, style = MaterialTheme.typography.titleMedium, color = p.textMuted, modifier = Modifier.alignByBaseline())
            }
        }
        if (text == null) {
            Spacer(Modifier.height(4.dp))
            Text("Not available right now", style = MaterialTheme.typography.bodyMedium, color = p.textMuted)
        }
        if (present.size >= 2) {
            Spacer(Modifier.height(16.dp))
            Sparkline(series, p.quality(sample?.let(metric::quality)), Modifier.fillMaxWidth().height(120.dp), strokeWidth = 2.dp)
            Spacer(Modifier.height(10.dp))
            // Four equal columns, so the figures sit at even intervals whatever their width.
            Row(Modifier.fillMaxWidth()) {
                Stat("Min", metric.format(present.min()), Modifier.weight(1f))
                Stat("Mean", metric.format(present.average()), Modifier.weight(1f))
                Stat("Max", metric.format(present.max()), Modifier.weight(1f))
                Stat("Readings", present.size.toString(), Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(metric.description, style = MaterialTheme.typography.bodyMedium, color = p.textMuted)
        Spacer(Modifier.height(20.dp))
        SecondaryButton("Hide from dashboard", onHide, Modifier.fillMaxWidth())
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = palette.textMuted)
        Text(value, style = NumericStyle.copy(fontWeight = FontWeight.SemiBold), color = palette.text)
    }
}

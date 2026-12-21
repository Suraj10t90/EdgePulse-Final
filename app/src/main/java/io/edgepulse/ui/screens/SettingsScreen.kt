@file:OptIn(ExperimentalLayoutApi::class)

package io.edgepulse.ui.screens

import androidx.compose.foundation.selection.toggleable
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.edgepulse.BuildConfig
import io.edgepulse.data.AppSettings
import io.edgepulse.data.ExportFormat
import io.edgepulse.model.Metric
import io.edgepulse.model.MetricGroup
import io.edgepulse.telemetry.ProbeMode
import io.edgepulse.telemetry.ProbeRoute
import io.edgepulse.ui.Format
import io.edgepulse.ui.LocalBottomInset
import io.edgepulse.ui.LocalTopInset
import io.edgepulse.ui.MainViewModel
import io.edgepulse.ui.ProbeDraft
import io.edgepulse.ui.ProbeTest
import io.edgepulse.ui.components.softClip
import io.edgepulse.ui.components.*
import io.edgepulse.ui.theme.palette
import java.util.Locale

private val INTERVALS = listOf(250L, 500L, 1000L, 2000L, 3000L, 5000L, 10_000L)
private val TIMEOUTS = listOf(250, 500, 1000, 2000, 5000)
private val PRESETS = listOf("DNS" to 53, "HTTP" to 80, "HTTPS" to 443, "iPerf3" to 5201, "N6 UPF" to 8080)

@Composable
fun SettingsScreen(vm: MainViewModel, settings: AppSettings) {
    Column(
        // The keyboard shrinks the scrolling area itself, so the focused field is brought into view.
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp + LocalTopInset.current, bottom = 24.dp + LocalBottomInset.current),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ScreenTitle("Settings")
        SamplingSection(vm, settings)
        ProbeSection(vm, settings)
        MetricsSection(vm, settings)
        ExportSection(vm, settings)
        AboutSection()
    }
}

/** Choices wrap onto further lines so that every option is visible without scrolling sideways. */
@Composable
private fun ChoiceRow(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** A short group of choices sharing one row equally, so none is left alone on a second line. */
@Composable
private fun EqualRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun SamplingSection(vm: MainViewModel, settings: AppSettings) {
    SectionTitle("Sampling")
    Panel(Modifier.fillMaxWidth()) {
        Text("Interval", style = MaterialTheme.typography.bodyLarge, color = palette.text)
        Text(
            "How often a reading is taken and, while recording, saved. The latency probe runs at the same rate.",
            style = MaterialTheme.typography.bodySmall, color = palette.textMuted,
        )
        Spacer(Modifier.height(10.dp))
        ChoiceRow {
            INTERVALS.forEach { ms -> Choice(Format.interval(ms), settings.intervalMs == ms, { vm.setInterval(ms) }) }
        }
    }
}

@Composable
private fun ProbeSection(vm: MainViewModel, settings: AppSettings) {
    val p = palette
    val saved = ProbeDraft.of(settings.probe)
    val draft = vm.probeDraft ?: saved
    fun edit(next: ProbeDraft) {
        vm.probeDraft = if (next == saved) null else next
    }

    SectionTitle("Latency probe")
    Panel(Modifier.fillMaxWidth()) {
        Text(
            "The host EdgePulse measures round-trip time against, for example a server behind the N6 interface of a packet core.",
            style = MaterialTheme.typography.bodySmall, color = p.textMuted,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(
                draft.host, { edit(draft.copy(host = it.trim())) }, "Host or IP", Modifier.weight(2f),
                error = draft.hostError, keyboardType = KeyboardType.Uri,
            )
            // An ICMP echo has no port. The field stays where it is, dimmed, so nothing reflows.
            Field(
                draft.port, { edit(draft.copy(port = it.filter(Char::isDigit).take(5))) }, "Port", Modifier.weight(1f),
                error = draft.portError, keyboardType = KeyboardType.Number, enabled = draft.mode == ProbeMode.TCP,
            )
        }
        Spacer(Modifier.height(14.dp))
        Label("Method")
        EqualRow {
            ProbeMode.entries.forEach { mode -> Choice(mode.label, draft.mode == mode, { edit(draft.copy(mode = mode)) }, Modifier.weight(1f)) }
        }
        Reveal(draft.mode == ProbeMode.TCP) {
            Spacer(Modifier.height(10.dp))
            Label("Port presets")
            ChoiceRow {
                PRESETS.forEach { (name, port) ->
                    Choice("$name $port", draft.port == port.toString(), { edit(draft.copy(port = port.toString())) })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Label("Route")
        EqualRow {
            ProbeRoute.entries.forEach { route ->
                Choice(route.short, draft.route == route, { edit(draft.copy(route = route)) }, Modifier.weight(1f), compact = true)
            }
        }
        val routeNote = remember { arrayOf("") }
        if (draft.route != ProbeRoute.DEFAULT) routeNote[0] = draft.route.label
        Reveal(draft.route != ProbeRoute.DEFAULT) {
            Spacer(Modifier.height(4.dp))
            Text(
                "Probes leave through ${routeNote[0]} even when another network is the default.",
                style = MaterialTheme.typography.bodySmall, color = p.textMuted,
            )
        }
        Spacer(Modifier.height(10.dp))
        Label("Timeout")
        EqualRow {
            TIMEOUTS.forEach { ms ->
                Choice(Format.interval(ms.toLong()), draft.timeoutMs == ms, { edit(draft.copy(timeoutMs = ms)) }, Modifier.weight(1f), compact = true)
            }
        }

        // One slot for the test's progress and its outcome. It opens once and keeps its height,
        // so running a test again does not move anything below it.
        val test = vm.probeTest
        val lastDone = remember { arrayOfNulls<ProbeTest.Done>(1) }
        if (test is ProbeTest.Done) lastDone[0] = test
        Reveal(test != ProbeTest.Idle) {
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) {
                Crossfade(test == ProbeTest.Running, animationSpec = tween(160), label = "probeTest") { running ->
                    val done = lastDone[0]
                    if (running || done == null) {
                        GlassProgress()
                    } else {
                        val rtt = done.result.rttMs
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(if (rtt != null) p.good else p.poor)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (rtt != null) String.format(Locale.US, "%s replied in %.1f ms (%s)", done.target, rtt, done.result.status)
                                else "${done.target}: ${done.result.status}",
                                style = MaterialTheme.typography.bodyMedium, color = p.text, maxLines = 2,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Reveal(vm.probeDirty) {
            Text("Unsaved changes", style = MaterialTheme.typography.labelLarge, color = p.text, fontWeight = FontWeight.SemiBold)
            Text(
                "Still probing ${settings.probe.targetLabel}",
                style = MaterialTheme.typography.bodySmall, color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Save", { vm.saveProbe() }, Modifier.weight(1f), enabled = draft.isValid)
                SecondaryButton("Discard", { vm.discardProbe() }, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
        }
        SecondaryButton(
            "Test this target", { vm.testProbe() }, Modifier.fillMaxWidth(),
            enabled = draft.isValid && vm.probeTest != ProbeTest.Running,
        )
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = palette.textMuted, modifier = Modifier.padding(bottom = 6.dp))
}

@Composable
private fun MetricsSection(vm: MainViewModel, settings: AppSettings) {
    val p = palette
    var info by remember { mutableStateOf<Metric?>(null) }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<String?>(null) }
    val enabled = settings.enabledMetrics

    SectionTitle("Metrics")
    Panel(Modifier.fillMaxWidth()) {
        Text(
            "Choose what appears on the dashboard and in CSV and PDF exports. Recordings always store every reading, so you can change this later without losing data.",
            style = MaterialTheme.typography.bodySmall, color = p.textMuted,
        )
        Spacer(Modifier.height(10.dp))
        Label("Templates")
        ChoiceRow {
            AppSettings.BUILT_IN_TEMPLATES.forEach { (name, keys) ->
                Choice(name, enabled == keys, { vm.setEnabledMetrics(keys) })
            }
            settings.templates.forEach { (name, keys) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Choice(name, enabled == keys, { vm.setEnabledMetrics(keys) })
                    IconAction(Icons.Outlined.Close, "Delete template $name", onClick = { removing = name })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Save template", { name = ""; naming = true }, Modifier.weight(1f), enabled = enabled.isNotEmpty())
            SecondaryButton("Clear all", { vm.setEnabledMetrics(emptySet()) }, Modifier.weight(1f), enabled = enabled.isNotEmpty())
        }
        Spacer(Modifier.height(4.dp))
        Spacer(Modifier.height(4.dp))
        SecondaryButton("Reset dashboard order", { vm.resetMetricOrder() }, Modifier.fillMaxWidth())
    }

    MetricGroup.entries.forEach { group ->
        val metrics = Metric.entries.filter { it.group == group }
        Panel(Modifier.fillMaxWidth(), padding = 8.dp) {
            Text(
                group.label, style = MaterialTheme.typography.titleSmall, color = p.text, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 4.dp),
            )
            metrics.forEach { metric ->
                val checked = metric.key in enabled
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .softClip(ControlShape)
                        .toggleable(value = checked, role = Role.Checkbox) { vm.setMetricEnabled(metric, it) }
                        .padding(start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassCheckbox(checked, Modifier.padding(horizontal = 10.dp))
                    Text(metric.label, style = MaterialTheme.typography.bodyLarge, color = p.text, modifier = Modifier.weight(1f))
                    if (metric.unit.isNotEmpty()) {
                        Text(metric.unit, style = MaterialTheme.typography.labelMedium, color = p.textMuted)
                    }
                    IconAction(Icons.Outlined.Info, "About ${metric.label}", onClick = { info = metric })
                }
            }
        }
    }

    GlassDialog(info, onDismiss = { info = null }, title = { it.label }, confirm = "Close", onConfirm = { info = null }, dismiss = null) { metric ->
        Text(metric.description, style = MaterialTheme.typography.bodyMedium, color = p.textMuted)
    }

    GlassDialog(
        if (naming) enabled.size else null,
        onDismiss = { naming = false },
        title = { "Save template" },
        confirm = "Save",
        onConfirm = { naming = false; vm.saveTemplate(name) },
        confirmEnabled = name.isNotBlank(),
        hasInput = true,
    ) { count ->
        Text("Name this set of $count metrics.", style = MaterialTheme.typography.bodyMedium, color = p.textMuted)
        Spacer(Modifier.height(12.dp))
        Field(name, { name = it.take(24) }, "Template name", Modifier.fillMaxWidth(), autoFocus = true)
    }

    GlassDialog(
        removing,
        onDismiss = { removing = null },
        title = { "Delete template?" },
        confirm = "Delete",
        onConfirm = { removing = null; vm.deleteTemplate(it) },
        destructive = true,
    ) { template ->
        Text("\"$template\" will be removed. Your current selection is not affected.", style = MaterialTheme.typography.bodyMedium, color = p.textMuted)
    }
}

@Composable
private fun ExportSection(vm: MainViewModel, settings: AppSettings) {
    SectionTitle("Export")
    Panel(Modifier.fillMaxWidth()) {
        Label("Default format")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExportFormat.entries.forEach { format ->
                Choice(format.name, settings.exportFormat == format, { vm.setExportFormat(format) }, Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(8.dp))
        SwitchRow(
            "Save automatically when recording stops",
            settings.autoExport,
            vm::setAutoExport,
            subtitle = "Writes each finished session to Downloads/EdgePulse in the default format.",
        )
    }
}

@Composable
private fun AboutSection() {
    SectionTitle("About")
    Panel(Modifier.fillMaxWidth()) {
        Text("EdgePulse ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyLarge, color = palette.text)
        Spacer(Modifier.height(4.dp))
        Text(
            "Network and device telemetry. Readings stay on this device unless you export, upload or serve them.",
            style = MaterialTheme.typography.bodySmall, color = palette.textMuted,
        )
    }
}

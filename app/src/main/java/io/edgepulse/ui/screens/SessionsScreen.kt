package io.edgepulse.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.edgepulse.data.AppSettings
import io.edgepulse.data.ExportFormat
import io.edgepulse.data.SessionEntity
import io.edgepulse.data.SessionRepository
import io.edgepulse.export.SessionStats
import io.edgepulse.model.Metric
import io.edgepulse.ui.Format
import io.edgepulse.ui.LocalBottomInset
import io.edgepulse.ui.LocalPageActive
import io.edgepulse.ui.LocalTopInset
import io.edgepulse.ui.MainViewModel
import io.edgepulse.ui.components.*
import io.edgepulse.ui.theme.NumericStyle
import io.edgepulse.ui.theme.palette

@Composable
fun SessionsScreen(vm: MainViewModel, settings: AppSettings) {
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val bin by vm.bin.collectAsStateWithLifecycle()
    var showBin by rememberSaveable { mutableStateOf(false) }
    // Kept out here so the list is where it was left when coming back from the recycle bin.
    val listState = rememberLazyListState()

    BackHandler(enabled = showBin && LocalPageActive.current) { showBin = false }

    // The recycle bin slides in over the list, and back out, like a page one level down.
    AnimatedContent(
        targetState = showBin,
        transitionSpec = {
            val direction = if (targetState) 1 else -1
            // A push: the new screen slides in from the side it lives on while the old one slides
            // out the other way, edge to edge, so the two never sit on top of each other.
            val push = tween<IntOffset>(340, easing = FastOutSlowInEasing)
            slideInHorizontally(push) { direction * it } togetherWith slideOutHorizontally(push) { -direction * it }
        },
        label = "bin",
    ) { inBin ->
        if (inBin) RecycleBin(vm, bin, onBack = { showBin = false })
        else SessionList(vm, settings, sessions, bin.size, listState, onOpenBin = { showBin = true })
    }
}

@Composable
private fun SessionList(
    vm: MainViewModel,
    settings: AppSettings,
    sessions: List<SessionEntity>,
    binCount: Int,
    listState: LazyListState,
    onOpenBin: () -> Unit,
) {
    val p = palette
    var openId by remember { mutableStateOf<Long?>(null) }
    var menu by remember { mutableStateOf(false) }
    val finished = sessions.count { !it.isActive }

    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp + LocalTopInset.current, bottom = 24.dp + LocalBottomInset.current),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "title") {
            ScreenTitle("Sessions") {
                GlassIconButton(onClick = onOpenBin, description = if (binCount == 0) "Recycle bin, empty" else "Recycle bin, $binCount items") {
                    Box {
                        Icon(Icons.Outlined.Delete, contentDescription = null, tint = p.text, modifier = Modifier.size(21.dp))
                        if (binCount > 0) CountBadge(binCount, Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-9).dp))
                    }
                }
                if (finished > 0) {
                    Spacer(Modifier.width(8.dp))
                    GlassIconButton(onClick = { menu = true }, description = "More actions") {
                        Icon(Icons.Outlined.MoreHoriz, contentDescription = null, tint = p.text, modifier = Modifier.size(21.dp))
                    }
                }
            }
        }
        if (sessions.isEmpty()) {
            item(key = "empty") {
                Panel(Modifier.fillMaxWidth()) {
                    Text("No sessions yet", style = MaterialTheme.typography.titleMedium, color = p.text)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Press the record button in the bar below to start one. Each recording is saved here and can be exported as CSV, JSON or a PDF report.",
                        style = MaterialTheme.typography.bodyMedium, color = p.textMuted,
                    )
                }
            }
        }
        items(sessions, key = { it.id }) { session ->
            // A removed row fades quickly, before its neighbours close the gap over it.
            Panel(
                Modifier.fillMaxWidth().animateItem(fadeInSpec = tween(180, delayMillis = 90), fadeOutSpec = tween(70), placementSpec = Motion.reflow()),
                onClick = { openId = session.id },
            ) {
                Text(session.name, style = MaterialTheme.typography.titleMedium, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                if (session.isActive) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(p.record)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Recording now · ${Format.samples(session.sampleCount)}",
                            style = NumericStyle, color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        "${Format.dateTime(session.startedAt)} · ${Format.duration(session.durationMs)} · ${Format.samples(session.sampleCount)}",
                        style = NumericStyle, color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    GlassSheet(sessions.firstOrNull { it.id == openId }, onDismiss = { openId = null }, title = "Session") { session ->
        SessionSheet(vm, settings, session, onClose = { openId = null })
    }

    GlassSheet(if (menu) Unit else null, onDismiss = { menu = false }, title = "Session actions") {
        Text("All sessions", style = MaterialTheme.typography.titleLarge, color = p.text, modifier = Modifier.padding(bottom = 10.dp))
        SheetAction(
            "Save all to Downloads as ${settings.exportFormat.name}", Icons.Outlined.SaveAlt,
            onClick = { menu = false; vm.saveAllToDownloads(settings.exportFormat) }, enabled = !vm.exporting,
        )
        SheetAction("Move all to recycle bin", Icons.Outlined.DeleteSweep, onClick = { menu = false; vm.deleteAllSessions() }, color = p.poor)
    }
}

/** How many sessions are in the recycle bin: just the number, beside the icon's corner. */
@Composable
private fun CountBadge(count: Int, modifier: Modifier = Modifier) {
    Text(
        if (count > 99) "99+" else count.toString(),
        style = NumericStyle.copy(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold),
        color = palette.text,
        maxLines = 1,
        softWrap = false,
        modifier = modifier,
    )
}

/** Deleted sessions, each restorable until it is removed for good. */
@Composable
private fun RecycleBin(vm: MainViewModel, bin: List<SessionEntity>, onBack: () -> Unit) {
    val p = palette
    var menu by remember { mutableStateOf(false) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var confirmPurge by remember { mutableStateOf<SessionEntity?>(null) }
    val now = System.currentTimeMillis()
    LaunchedEffect(Unit) { vm.purgeExpiredBin() }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp + LocalTopInset.current, bottom = 24.dp + LocalBottomInset.current),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "title") {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassIconButton(onClick = onBack, description = "Back to sessions") {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null, tint = p.text, modifier = Modifier.size(21.dp))
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    "Recycle bin", style = MaterialTheme.typography.headlineSmall, color = p.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (bin.isNotEmpty()) {
                    GlassIconButton(onClick = { menu = true }, description = "More actions") {
                        Icon(Icons.Outlined.MoreHoriz, contentDescription = null, tint = p.text, modifier = Modifier.size(21.dp))
                    }
                }
            }
        }
        item(key = "note") {
            Text(
                if (bin.isEmpty()) "The recycle bin is empty. Sessions you delete are kept here for ${SessionRepository.BIN_RETENTION_DAYS} days before they are removed for good."
                else "Deleted sessions are kept for ${SessionRepository.BIN_RETENTION_DAYS} days, then removed for good.",
                style = MaterialTheme.typography.bodyMedium, color = p.textMuted, modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
        items(bin, key = { it.id }) { session ->
            val deletedAt = session.deletedAt ?: now
            val daysLeft = (SessionRepository.BIN_RETENTION_DAYS - (now - deletedAt) / DAY_MS).coerceAtLeast(1)
            Panel(Modifier.fillMaxWidth().animateItem(fadeInSpec = tween(180, delayMillis = 90), fadeOutSpec = tween(70), placementSpec = Motion.reflow())) {
                Text(session.name, style = MaterialTheme.typography.titleMedium, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                Text(
                    "${Format.dateTime(session.startedAt)} · ${Format.duration(session.durationMs)} · ${Format.samples(session.sampleCount)}",
                    style = NumericStyle, color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "Deleted ${Format.ago(deletedAt, now)} · removed in $daysLeft ${if (daysLeft == 1L) "day" else "days"}",
                    style = NumericStyle, color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("Restore", { vm.restoreSession(session) }, Modifier.weight(1f))
                    SecondaryButton("Delete forever", { confirmPurge = session }, Modifier.weight(1f), color = p.poor)
                }
            }
        }
    }

    GlassSheet(if (menu) Unit else null, onDismiss = { menu = false }, title = "Recycle bin actions") {
        Text("Recycle bin", style = MaterialTheme.typography.titleLarge, color = p.text, modifier = Modifier.padding(bottom = 10.dp))
        SheetAction("Restore all", Icons.Outlined.RestoreFromTrash, onClick = { menu = false; vm.restoreAll() })
        SheetAction("Empty recycle bin", Icons.Outlined.DeleteForever, onClick = { menu = false; confirmEmpty = true }, color = p.poor)
    }
    GlassDialog(
        if (confirmEmpty) bin.size else null,
        onDismiss = { confirmEmpty = false },
        title = { "Empty the recycle bin?" },
        confirm = "Empty bin",
        onConfirm = { confirmEmpty = false; vm.emptyBin() },
        destructive = true,
    ) { count ->
        Text(
            "$count ${if (count == 1) "session" else "sessions"} will be permanently deleted. This cannot be undone. Files already saved to Downloads are kept.",
            style = MaterialTheme.typography.bodyMedium, color = p.textMuted,
        )
    }
    GlassDialog(
        confirmPurge,
        onDismiss = { confirmPurge = null },
        title = { "Delete forever?" },
        confirm = "Delete forever",
        onConfirm = { confirmPurge = null; vm.deleteForever(it) },
        destructive = true,
    ) { session ->
        Text(
            "\"${session.name}\" and its ${Format.samples(session.sampleCount)} will be permanently deleted. This cannot be undone.",
            style = MaterialTheme.typography.bodyMedium, color = p.textMuted,
        )
    }
}

private const val DAY_MS = 24L * 60 * 60 * 1000

@Composable
private fun ColumnScope.SessionSheet(vm: MainViewModel, settings: AppSettings, session: SessionEntity, onClose: () -> Unit) {
    val p = palette
    var format by remember { mutableStateOf(settings.exportFormat) }
    var renaming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(session.name) }
    // A finished session is summarised once. A running one is refreshed only every so often:
    // each refresh reads the whole session, which must not happen on every new reading.
    val refresh = if (session.isActive) session.sampleCount / 20 else session.sampleCount
    val stats by produceState<SessionStats?>(null, session.id, refresh) { value = vm.summarise(session) }
    LaunchedEffect(session.id) { vm.exportMessage = null }

    Text(session.name, style = MaterialTheme.typography.titleLarge, color = p.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.height(4.dp))
    Text(
        "${Format.dateTime(session.startedAt)} · ${Format.duration(session.durationMs)} · ${Format.samples(session.sampleCount)} · every ${Format.interval(session.intervalMs)}",
        style = NumericStyle, color = p.textMuted,
    )
    Text("Probe ${session.probeTarget} · device ${session.deviceId}", style = NumericStyle, color = p.textMuted)

    Spacer(Modifier.height(20.dp))
    Text("Summary", style = MaterialTheme.typography.titleSmall, color = p.textMuted)
    Spacer(Modifier.height(8.dp))
    val current = stats
    if (current == null) {
        GlassProgress(Modifier.padding(vertical = 10.dp))
    } else {
        val rows = SUMMARY_METRICS.filter { (current.stats[it]?.count ?: 0) > 0 }
        if (rows.isEmpty()) {
            Text("No numeric readings in this session.", style = MaterialTheme.typography.bodyMedium, color = p.textMuted)
        } else {
            SummaryRow("", "Min", "Mean", "Max", header = true)
            rows.forEach { metric ->
                val s = current.stats.getValue(metric)
                val unit = if (metric.unit.isEmpty()) "" else " (${metric.unit})"
                SummaryRow(metric.label + unit, metric.format(s.min), metric.format(s.mean), metric.format(s.max))
            }
        }
    }

    if (!session.isActive) {
        Spacer(Modifier.height(20.dp))
        Text("Export", style = MaterialTheme.typography.titleSmall, color = p.textMuted)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExportFormat.entries.forEach { f ->
                Choice(f.name, selected = format == f, onClick = { format = f }, modifier = Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(8.dp))
        // The description changes with the chip, fading rather than cutting. Two lines are always
        // reserved, so choosing a format does not shift what is below.
        Crossfade(format, animationSpec = tween(160), label = "formatNote") { chosen ->
            Text(
                when (chosen) {
                    ExportFormat.CSV -> "One row per reading with the metrics selected in Settings. Opens in any spreadsheet."
                    ExportFormat.JSON -> "Every field of every reading, with session details. Best for scripts."
                    ExportFormat.PDF -> "A summary report with statistics and charts."
                },
                style = MaterialTheme.typography.bodySmall, color = p.textMuted, minLines = 2,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Not dimmed while an export runs: it takes a moment, and a flash to grey and back
            // reads as a glitch. A second tap in that moment is simply ignored.
            PrimaryButton("Save to Downloads", { vm.saveToDownloads(session, format) }, Modifier.weight(1.5f))
            SecondaryButton("Share", { vm.share(session, format) }, Modifier.weight(1f))
        }
        if (settings.ftp.isConfigured) {
            Spacer(Modifier.height(10.dp))
            SecondaryButton("Upload to FTP server", { vm.uploadSession(session) }, Modifier.fillMaxWidth())
        }
        val exportMessage = vm.exportMessage
        val heldMessage = remember { arrayOf("") }
        if (exportMessage != null) heldMessage[0] = exportMessage
        Reveal(exportMessage != null) {
            Spacer(Modifier.height(12.dp))
            Text(
                heldMessage[0], style = MaterialTheme.typography.bodyMedium,
                color = if (heldMessage[0].contains("failed", ignoreCase = true)) p.poor else p.text,
            )
        }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Rename", { name = session.name; renaming = true }, Modifier.weight(1f))
            // No confirmation: the session goes to the recycle bin and the snackbar offers Undo.
            SecondaryButton("Delete", { onClose(); vm.deleteSession(session) }, Modifier.weight(1f), color = p.poor)
        }
    } else {
        Spacer(Modifier.height(16.dp))
        Text(
            "This session is still recording. Stop it with the record button to export it.",
            style = MaterialTheme.typography.bodyMedium, color = p.textMuted,
        )
    }

    val valid = name.isNotBlank()
    GlassDialog(
        if (renaming) session else null,
        onDismiss = { renaming = false },
        title = { "Rename session" },
        confirm = "Rename",
        onConfirm = { renaming = false; vm.renameSession(it, name) },
        confirmEnabled = valid,
        hasInput = true,
    ) {
        Field(
            name, { name = it.take(SessionRepository.MAX_NAME_LENGTH) }, "Name", Modifier.fillMaxWidth(),
            error = if (name.isBlank()) "Enter a name" else null, autoFocus = true, reserveError = true,
        )
    }
}

private val SUMMARY_METRICS = listOf(
    Metric.RTT, Metric.JITTER, Metric.LOSS, Metric.DL, Metric.UL, Metric.RSRP, Metric.RSRQ, Metric.SINR,
    Metric.SS_RSRP, Metric.WIFI_RSSI, Metric.CPU, Metric.TEMPERATURE,
)

@Composable
private fun SummaryRow(label: String, min: String, mean: String, max: String, header: Boolean = false) {
    val p = palette
    val style = if (header) MaterialTheme.typography.labelMedium else NumericStyle
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        // The label column is the wide one; the three figures share the rest equally.
        Text(label, style = style, color = p.textMuted, modifier = Modifier.weight(2.1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        listOf(min, mean, max).forEach {
            Text(
                it, style = style, color = if (header) p.textMuted else p.text, fontWeight = if (header) null else FontWeight.Medium,
                modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, textAlign = TextAlign.End,
            )
        }
    }
}

/** A yes-or-no question about something that cannot be undone. */
@Composable
fun ConfirmDialog(visible: Boolean, title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    GlassDialog(
        if (visible) text else null, onDismiss = onDismiss, title = { title }, confirm = confirm,
        onConfirm = { onConfirm() }, destructive = true,
    ) { body -> Text(body, style = MaterialTheme.typography.bodyMedium, color = palette.textMuted) }
}

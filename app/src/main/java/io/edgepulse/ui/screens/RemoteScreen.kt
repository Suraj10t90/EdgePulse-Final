package io.edgepulse.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.edgepulse.data.AppSettings
import io.edgepulse.remote.ServerState
import io.edgepulse.ui.Format
import io.edgepulse.ui.FtpDraft
import io.edgepulse.ui.LocalBottomInset
import io.edgepulse.ui.LocalTopInset
import io.edgepulse.ui.MainViewModel
import io.edgepulse.ui.components.*
import io.edgepulse.ui.theme.CodeStyle
import io.edgepulse.ui.theme.NumericStyle
import io.edgepulse.ui.theme.palette

@Composable
fun RemoteScreen(vm: MainViewModel, settings: AppSettings) {
    Column(
        // The keyboard shrinks the scrolling area itself, so the focused field is brought into view.
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp + LocalTopInset.current, bottom = 24.dp + LocalBottomInset.current),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ScreenTitle("Remote")
        DeviceSection(vm, settings)
        ApiSection(vm, settings)
        FtpSection(vm, settings)
    }
}

@Composable
private fun DeviceSection(vm: MainViewModel, settings: AppSettings) {
    var id by remember(settings.deviceId) { mutableStateOf(settings.deviceId) }
    SectionTitle("Device")
    Panel(Modifier.fillMaxWidth()) {
        Text(
            "Identifies this phone in exports, uploads and API responses.",
            style = MaterialTheme.typography.bodySmall, color = palette.textMuted,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            Field(id, { id = it.take(64) }, "Device ID", Modifier.weight(1f), error = if (id.isBlank()) "Required" else null)
            PrimaryButton("Save", { vm.setDeviceId(id) }, Modifier.height(FieldHeight), enabled = id.isNotBlank() && id.trim() != settings.deviceId)
        }
    }
}

@Composable
private fun ApiSection(vm: MainViewModel, settings: AppSettings) {
    val p = palette
    val http = settings.http
    val state by vm.serverState.collectAsStateWithLifecycle()
    val log by vm.accessLog.collectAsStateWithLifecycle()
    val latest by vm.latest.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    var port by remember(http.port) { mutableStateOf(http.port.toString()) }
    val portValue = port.toIntOrNull()?.takeIf { it in 1024..65535 }

    SectionTitle("Local API")
    Panel(Modifier.fillMaxWidth()) {
        SwitchRow(
            "Serve telemetry over HTTP",
            http.enabled,
            { vm.setHttp(http.copy(enabled = it)) },
            subtitle = "Lets another machine on the same network pull live readings while EdgePulse is open or recording.",
        )
        Reveal(http.enabled) {
            Spacer(Modifier.height(6.dp))
            val (color, text) = when (val s = state) {
                is ServerState.Running -> p.good to "Listening on port ${s.port}"
                is ServerState.Failed -> p.poor to s.reason
                ServerState.Stopped -> p.textMuted to "Stopped"
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(color)
                Spacer(Modifier.width(8.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium, color = p.text)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                Field(
                    port, { port = it.filter(Char::isDigit).take(5) }, "Port", Modifier.weight(1f),
                    error = if (portValue == null) "1024 to 65535" else null, keyboardType = KeyboardType.Number,
                )
                SecondaryButton(
                    "Apply", { portValue?.let { vm.setHttp(http.copy(port = it)) } }, Modifier.height(FieldHeight),
                    enabled = portValue != null && portValue != http.port,
                )
            }
            SwitchRow(
                "Require access token",
                http.requireToken,
                { vm.setHttp(http.copy(requireToken = it)) },
                subtitle = if (http.requireToken) "Requests must send the token below." else "Anyone on this network can read your telemetry.",
            )
            Reveal(http.requireToken) {
                Spacer(Modifier.height(6.dp))
                CodeBlock(http.token)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Copy token", { clipboard.setText(AnnotatedString(http.token)) }, Modifier.weight(1f))
                    SecondaryButton("Regenerate", { vm.regenerateToken() }, Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(12.dp))
            val host = latest?.ipAddress ?: "<phone-ip>"
            val auth = if (http.requireToken) " -H \"Authorization: Bearer ${http.token}\"" else ""
            Text("Example", style = MaterialTheme.typography.labelMedium, color = p.textMuted)
            Spacer(Modifier.height(8.dp))
            CodeBlock("curl$auth http://$host:${http.port}/api/v1/samples?n=20")
            Spacer(Modifier.height(6.dp))
            Text(
                "Endpoints: /api/v1/status, /api/v1/latest, /api/v1/samples and /logs (legacy format). HTTP is not encrypted, so use it on networks you trust.",
                style = MaterialTheme.typography.bodySmall, color = p.textMuted,
            )
            if (log.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent requests", style = MaterialTheme.typography.labelMedium, color = p.textMuted, modifier = Modifier.weight(1f))
                    TextAction("Clear", vm::clearAccessLog)
                }
                log.take(8).forEach { entry ->
                    Text(
                        "${Format.clock(entry.time)}  ${entry.status}  ${entry.client}  ${entry.request}" +
                            if (entry.note.isNotEmpty()) "  (${entry.note})" else "",
                        style = NumericStyle.copy(fontSize = 12.sp),
                        color = if (entry.status >= 400) p.poor else p.textMuted,
                        maxLines = 2,
                    )
                }
            }
        }
    }
}

@Composable
private fun FtpSection(vm: MainViewModel, settings: AppSettings) {
    val p = palette
    val saved = FtpDraft.of(settings.ftp)
    val draft = vm.ftpDraft ?: saved
    val console by vm.ftpConsole.collectAsStateWithLifecycle()
    val busy by vm.ftpBusy.collectAsStateWithLifecycle()
    var showPassword by remember { mutableStateOf(false) }
    fun edit(next: FtpDraft) {
        vm.ftpDraft = if (next == saved) null else next
    }

    SectionTitle("FTP upload")
    Panel(Modifier.fillMaxWidth()) {
        Text(
            "Pushes readings to an FTP server as JSON. FTP sends the password and data unencrypted, so use it on networks you trust.",
            style = MaterialTheme.typography.bodySmall, color = p.textMuted,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(draft.host, { edit(draft.copy(host = it.trim())) }, "Server", Modifier.weight(2f), keyboardType = KeyboardType.Uri)
            Field(
                draft.port, { edit(draft.copy(port = it.filter(Char::isDigit).take(5))) }, "Port", Modifier.weight(1f),
                error = draft.portError, keyboardType = KeyboardType.Number,
            )
        }
        Spacer(Modifier.height(8.dp))
        Field(draft.username, { edit(draft.copy(username = it)) }, "Username", Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        run {
            Field(
                draft.password, { edit(draft.copy(password = it)) }, "Password", Modifier.fillMaxWidth(),
                keyboardType = KeyboardType.Password,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailing = {
                    IconAction(
                        if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        if (showPassword) "Hide password" else "Show password",
                        onClick = { showPassword = !showPassword },
                    )
                },
            )
        }
        Spacer(Modifier.height(8.dp))
        Field(draft.remoteDir, { edit(draft.copy(remoteDir = it)) }, "Remote folder", Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Field(draft.hostId, { edit(draft.copy(hostId = it.take(64))) }, "Host ID", Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Field(
            draft.limit, { edit(draft.copy(limit = it.filter(Char::isDigit).take(4))) }, "Readings per upload", Modifier.fillMaxWidth(),
            error = draft.limitError, keyboardType = KeyboardType.Number,
        )
        SwitchRow(
            "Auto-upload while recording",
            draft.auto,
            { edit(draft.copy(auto = it)) },
            subtitle = "Sends the latest readings on a timer and the full session when recording stops.",
        )
        Reveal(draft.auto) {
            Field(
                draft.autoInterval, { edit(draft.copy(autoInterval = it.filter(Char::isDigit).take(4))) },
                "Upload every (seconds)", Modifier.fillMaxWidth(), error = draft.intervalError, keyboardType = KeyboardType.Number,
            )
        }
        Spacer(Modifier.height(10.dp))
        Reveal(vm.ftpDirty) {
            Text("Unsaved changes", style = MaterialTheme.typography.labelLarge, color = p.text, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Save", { vm.saveFtp() }, Modifier.weight(1f), enabled = draft.isValid)
                SecondaryButton("Discard", { vm.discardFtp() }, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Test connection", { vm.testFtp() }, Modifier.weight(1f), enabled = !busy && draft.host.isNotBlank() && draft.isValid)
            SecondaryButton("Upload now", { vm.uploadNow() }, Modifier.weight(1f), enabled = !busy && !vm.ftpDirty && settings.ftp.isConfigured)
        }
        Reveal(busy) {
            Spacer(Modifier.height(10.dp))
            GlassProgress()
        }
        if (console.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Activity", style = MaterialTheme.typography.labelMedium, color = p.textMuted, modifier = Modifier.weight(1f))
                TextAction("Clear", vm::clearFtpConsole)
            }
            CodeBlock(console.takeLast(14).joinToString("\n"))
        }
    }
}

@Composable
private fun CodeBlock(text: String) {
    val p = palette
    SelectionContainer {
        Text(
            text,
            style = CodeStyle,
            color = p.text,
            modifier = Modifier.fillMaxWidth().glassControl(p).padding(12.dp),
        )
    }
}

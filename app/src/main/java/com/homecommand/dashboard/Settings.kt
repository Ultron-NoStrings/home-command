package com.homecommand.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
fun SettingsDialog(vm: HomeViewModel, onClose: () -> Unit) {
    var c by remember { mutableStateOf(vm.config) }
    // Keep a freshly paired Hue key in the draft.
    LaunchedEffect(vm.config.hueKey) { c = c.copy(hueKey = vm.config.hueKey) }
    val a = LocalAccent.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(HC.Bg).safeDrawingPadding().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("SETUP & SETTINGS", color = HC.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Stored only on this tablet · all control is direct on your home LAN", color = HC.Dim, fontSize = 12.sp)
                }
                HCButton("Cancel") { onClose() }
                Spacer(Modifier.width(10.dp))
                HCButton("Save", active = true) { vm.update(c); onClose() }
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    HCCard("Appearance & Kiosk") {
                        Text("Accent theme", color = HC.Dim, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ACCENTS.forEach { t -> Pill(t.label, dot = t.color, active = c.theme == t.id) { c = c.copy(theme = t.id); vm.setTheme(t.id) } }
                        }
                        ToggleRow("Keep screen on", c.keepScreenOn) { c = c.copy(keepScreenOn = it) }
                        ToggleRow("Immersive fullscreen (kiosk)", c.immersive) { c = c.copy(immersive = it) }
                        Field("Auto-cycle camera strip (seconds, 0 = off)", c.autoCycleSec.toString(), number = true) {
                            c = c.copy(autoCycleSec = it.filter(Char::isDigit).take(4).toIntOrNull() ?: 0)
                        }
                    }
                    HCCard("UniFi Protect", subtitle = vm.protectStatus) {
                        Field("Dream Machine Pro IP", c.udmHost) { c = c.copy(udmHost = it.trim()) }
                        Field("Protect local API key (Control Plane → Integrations)", c.protectApiKey, secret = true) { c = c.copy(protectApiKey = it.trim()) }
                        ToggleRow("Prefer snapshot polling (lighter than RTSP)", c.preferSnapshots) { c = c.copy(preferSnapshots = it) }
                        Field("Camera order (main + strip, comma separated)", c.primaryCams) { c = c.copy(primaryCams = it) }
                        Field("Manual RTSP overrides — one per line: Camera Name=rtsp://…", c.rtspOverrides, lines = 3) { c = c.copy(rtspOverrides = it) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HCButton("Save & fetch cameras", active = true) { vm.update(c); vm.fetchCamerasNow() }
                            HCButton("Enable RTSPS on all cameras") { vm.update(c); vm.enableAllStreams() }
                        }
                        val action = vm.protectAction
                        if (action != null) {
                            val bad = action.contains("rejected") || action.contains("Couldn't") || action.contains("not reachable") || action.contains("first")
                            Text(
                                action,
                                Modifier.clip(RoundedCornerShape(10.dp))
                                    .background(if (bad) HC.Warn.copy(alpha = 0.16f) else a.color.copy(alpha = 0.16f))
                                    .border(1.dp, if (bad) HC.Warn else a.color, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                color = if (bad) HC.Warn else HC.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                            )
                        }
                        Text("Both buttons save immediately. Snapshots work as soon as the cameras are fetched; RTSPS was already enabled on the connected cameras for v1.1.", color = HC.Faint, fontSize = 11.sp)
                    }
                    HCCard("Linked tiles", subtitle = "Optional app links or web pages opened on tap") {
                        Field("Lutron Caséta link", c.lutronLink) { c = c.copy(lutronLink = it.trim()) }
                        Field("Nest thermostat link", c.nestLink) { c = c.copy(nestLink = it.trim()) }
                        Field("Hearth calendar link", c.hearthLink) { c = c.copy(hearthLink = it.trim()) }
                        Field("LG washer (ThinQ) link", c.washerLink) { c = c.copy(washerLink = it.trim()) }
                        Field("Water heater link", c.waterHeaterLink) { c = c.copy(waterHeaterLink = it.trim()) }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    HCCard("Philips Hue", subtitle = vm.hueStatus) {
                        Field("Hue Bridge IP", c.hueHost) { c = c.copy(hueHost = it.trim()) }
                        Text(if (c.hueKey.isBlank()) "App key: not paired" else "App key: saved on tablet (…${c.hueKey.takeLast(4)})", color = HC.Dim, fontSize = 12.sp)
                        val p = vm.pairing
                        if (p != null) Text(p, color = a.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HCButton(if (p == null) "Pair Hue Bridge (press link button)" else "Waiting for link button…", active = p == null, enabled = p == null) {
                                vm.update(c); vm.pairHue()
                            }
                            if (c.hueKey.isNotBlank()) HCButton("Forget key") { c = c.copy(hueKey = "") }
                        }
                        Field("Movie Mode rooms (names contain, comma separated)", c.movieRooms) { c = c.copy(movieRooms = it) }
                    }
                    HCCard("Lutron Caséta", subtitle = vm.lutronStatus) {
                        Field("Lutron Hub IP", c.lutronHost) { c = c.copy(lutronHost = it.trim()) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(if (vm.lutronConnected) true else false)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                (if (vm.lutronConnected) "LEAP connected" else "LEAP not connected") + " · " + vm.lutronZones.size + " switches & dimmers" +
                                    (if (vm.lutronScenes.any { it.name.equals("Emergency", true) }) " · Emergency scene" else ""),
                                color = HC.Dim, fontSize = 12.sp,
                            )
                        }
                        Text("Uses the hub's client certificate supplied locally at build time (mutual TLS, port 8081). Status updates live when a wall switch is flipped.", color = HC.Faint, fontSize = 11.sp)
                    }
                    HCCard("Denon AVR-X3500H") {
                        Field("Denon IP", c.denonHost) { c = c.copy(denonHost = it.trim()) }
                        Field("Inputs — one per line: Label=Denon source code", c.denonInputs, lines = 5) { c = c.copy(denonInputs = it) }
                        Text("Codes: SAT/CBL, GAME, MPLAY, BD, TV, AUX1, AUX2, DVD, BT, NET", color = HC.Faint, fontSize = 11.sp)
                    }
                    HCCard("Logitech Harmony Hub") {
                        Field("Harmony Hub IP", c.harmonyHost) { c = c.copy(harmonyHost = it.trim()) }
                        Field("Activities — one per line: Label=activity ID", c.harmonyActivities, lines = 4) { c = c.copy(harmonyActivities = it) }
                    }
                    HCCard("Connection health") {
                        HCButton("Test Home LAN", active = true) { vm.update(c); vm.testLan() }
                        vm.lanChecks.forEach { ch ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusDot(ch.ok)
                                Spacer(Modifier.width(8.dp))
                                Text(ch.label, color = HC.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Text(ch.target, color = HC.Dim, fontSize = 12.sp)
                                Spacer(Modifier.width(10.dp))
                                Text(when (ch.ok) { true -> "OK"; false -> "No route"; null -> "…" }, color = if (ch.ok == false) HC.Warn else HC.Dim, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = HC.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = onChange, colors = accentSwitchColors())
    }
}

@Composable
private fun Field(label: String, value: String, secret: Boolean = false, number: Boolean = false, lines: Int = 1, onChange: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = onChange,
        label = { Text(label, fontSize = 12.sp) },
        singleLine = lines == 1, minLines = lines,
        visualTransformation = if (secret && !show) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else if (secret) KeyboardType.Password else KeyboardType.Text),
        trailingIcon = if (secret) ({ TextButton(onClick = { show = !show }) { Text(if (show) "Hide" else "Show", color = HC.Dim, fontSize = 12.sp) } }) else null,
        colors = hcFieldColors(),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)),
    )
}

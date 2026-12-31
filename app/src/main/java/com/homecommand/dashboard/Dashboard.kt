package com.homecommand.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@Composable
fun Dashboard(vm: HomeViewModel) {
    var showSettings by remember { mutableStateOf(false) }
    var hueSheetRoom by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<Int?>(null) }
    Box(Modifier.fillMaxSize().background(HC.Bg).safeDrawingPadding()) {
        Column(Modifier.fillMaxSize()) {
            Header(vm, onSettings = { showSettings = true })
            Row(
                Modifier.weight(1f).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CameraPanel(vm, Modifier.weight(0.58f).fillMaxHeight()) { expanded = it }
                Column(
                    Modifier.weight(0.42f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    EntertainmentCard(vm)
                    LightingCard(vm, openHue = { hueSheetRoom = it }) { showSettings = true }
                    HomeStatusCard(vm) { showSettings = true }
                }
            }
        }
        val msg = vm.message
        if (msg != null) {
            LaunchedEffect(msg) { delay(3500); vm.message = null }
            Text(
                msg,
                Modifier.align(Alignment.BottomCenter).padding(24.dp).clip(RoundedCornerShape(12.dp)).background(HC.Card2)
                    .border(1.dp, LocalAccent.current.color, RoundedCornerShape(12.dp)).padding(horizontal = 18.dp, vertical = 12.dp),
                color = HC.Text, fontSize = 14.sp,
            )
        }
    }
    expanded?.let { CameraFullscreen(vm, it) { expanded = null } }
    if (showSettings) SettingsDialog(vm) { showSettings = false }
    hueSheetRoom?.let { id -> HueControlSheet(vm, id) { hueSheetRoom = null } }
}

@Composable
fun Header(vm: HomeViewModel, onSettings: () -> Unit) {
    val a = LocalAccent.current
    val now by produceState(ZonedDateTime.now(ET)) { while (true) { value = ZonedDateTime.now(ET); delay(1000) } }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text("HOME COMMAND", color = HC.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
            Text("Sokovia Protocol · Local Control", color = a.text, fontSize = 11.sp, letterSpacing = 1.2.sp)
        }
        Spacer(Modifier.width(28.dp))
        Column {
            Text(now.format(DateTimeFormatter.ofPattern("h:mm")), color = HC.Text, fontSize = 30.sp, fontWeight = FontWeight.Light)
        }
        Spacer(Modifier.width(8.dp))
        Column {
            Text(now.format(DateTimeFormatter.ofPattern("a")) + " ET", color = HC.Dim, fontSize = 11.sp)
            Text(now.format(DateTimeFormatter.ofPattern("EEE, MMM d")), color = HC.Dim, fontSize = 12.sp)
        }
        Spacer(Modifier.width(24.dp))
        val w = vm.weather
        Column {
            Text(if (w != null) "${w.tempF}°F  ${WeatherApi.label(w.code)}" else "Weather —", color = HC.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(if (w != null) "${BuildConfig.WEATHER_LABEL} · H ${w.hi}° L ${w.lo}° · ${w.wind} mph · ${w.humidity}%" else BuildConfig.WEATHER_LABEL, color = HC.Dim, fontSize = 11.sp)
        }
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ACCENTS.forEach { t -> Pill(t.short, dot = t.color, active = t.id == a.id) { vm.setTheme(t.id) } }
        }
        Spacer(Modifier.width(12.dp))
        HCButton(if (vm.config.immersive) "Exit kiosk" else "⛶ Kiosk", active = vm.config.immersive) {
            vm.update(vm.config.copy(immersive = !vm.config.immersive))
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(HC.Card2).border(1.dp, HC.Line, RoundedCornerShape(12.dp)).clickable(onClick = onSettings),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Settings, "Settings", tint = HC.Text) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntertainmentCard(vm: HomeViewModel) {
    val a = LocalAccent.current
    val d = vm.denon
    val inputs = parsePairs(vm.config.denonInputs)
    val acts = parsePairs(vm.config.harmonyActivities)
    val sub = if (d == null) "Denon AVR-X3500H · not reachable (${vm.config.denonHost})"
    else "Denon AVR-X3500H · ${if (d.power) "On" else "Standby"} · ${d.input} · ${d.volumeDb?.let { "%.1f dB".format(it) } ?: "—"}${if (d.mute) " · Muted" else ""}"
    HCCard("Entertainment Center", subtitle = sub, trailing = { StatusDot(d?.let { true } ?: false) }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HCButton("Power On", Modifier.weight(1f), active = d?.power == true) { vm.denonCmd("PWON") }
            HCButton("Standby", Modifier.weight(1f), active = d?.power == false) { vm.denonCmd("PWSTANDBY") }
            HCButton(if (d?.mute == true) "Unmute" else "Mute", Modifier.weight(1f), active = d?.mute == true) { vm.denonCmd(if (d?.mute == true) "MUOFF" else "MUON") }
            HCButton("Vol −", Modifier.weight(1f)) { vm.denonCmd("MVDOWN") }
            HCButton("Vol +", Modifier.weight(1f)) { vm.denonCmd("MVUP") }
        }
        var dragging by remember { mutableStateOf<Float?>(null) }
        val cur = (dragging ?: d?.absolute?.toFloat() ?: 30f).coerceIn(0f, 70f)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("VOL", color = HC.Dim, fontSize = 11.sp, letterSpacing = 1.sp)
            Slider(
                value = cur, onValueChange = { dragging = it }, valueRange = 0f..70f,
                onValueChangeFinished = { dragging?.let { vm.denonVolume((it * 2).roundToInt() / 2.0) }; dragging = null },
                colors = accentSliderColors(), modifier = Modifier.weight(1f).padding(horizontal = 10.dp), enabled = d != null,
            )
            Text("%.1f".format(cur), color = a.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Text("INPUT", color = HC.Dim, fontSize = 11.sp, letterSpacing = 1.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            inputs.forEach { (label, code) ->
                HCButton(label, active = d?.input.equals(code, true)) { vm.denonCmd("SI$code") }
            }
        }
        Text("HARMONY ACTIVITIES · LG TV · Game Console · Streaming", color = HC.Dim, fontSize = 11.sp, letterSpacing = 1.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            acts.forEach { (label, id) ->
                HCButton(label, active = vm.harmonyActivity == id) { vm.harmonyStart(label, id) }
            }
        }
        HorizontalDivider(color = HC.Line)
        val lg = vm.lgOnline
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusDot(lg)
            Column(Modifier.weight(1f)) {
                Text("LG C9 TV", color = HC.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    when (lg) { true -> "LG C9 · ON"; false -> "LG C9 · STANDBY"; null -> "LG C9 · checking…" } + " · Wi-Fi wake / IP control",
                    color = HC.Dim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            HCButton("TV On", active = lg == true) { vm.lgWake() }
            HCButton("TV Off") { vm.lgOff() }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LightingCard(vm: HomeViewModel, openHue: (String) -> Unit, openSettings: () -> Unit) {
    val paired = vm.config.hueKey.isNotBlank()
    val a = LocalAccent.current
    var tab by rememberSaveable { mutableStateOf("All") }
    val hueN = vm.hueGroups.size
    val lutN = vm.lutronZones.size
    val sub = "Hue · ${vm.hueStatus}   |   Lutron Caséta · ${vm.lutronStatus}"
    HCCard("Lighting", subtitle = sub, trailing = {
        StatusDot(if (!paired) null else vm.hueGroups.isNotEmpty())
        Spacer(Modifier.width(4.dp))
        StatusDot(if (vm.lutronConnected) true else false)
    }) {
        // Segmented All | Hue | Lutron selector
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(HC.Bg).border(1.dp, HC.Line, RoundedCornerShape(12.dp)).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            listOf("All" to "All (${hueN + lutN})", "Hue" to "Hue (${hueN})", "Lutron" to "Lutron (${lutN})").forEach { (id, label) ->
                val sel = tab == id
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (sel) a.color else Color.Transparent)
                        .clickable { tab = id }.padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, color = if (sel) a.onAccent else HC.Dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
            }
        }

        if (tab != "Lutron") {
            if (tab == "All") SectionLabel("PHILIPS HUE")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Movie Mode", "All On", "Night", "All Off").forEach { sc ->
                    HCButton(sc, Modifier.weight(1f), enabled = paired) { vm.hueScene(sc) }
                }
            }
            if (!paired) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Hue Bridge not paired yet.", color = HC.Dim, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    HCButton("Pair in Settings", active = true, onClick = openSettings)
                }
            }
            vm.hueGroups.forEach { g ->
                var drag by remember(g.id) { mutableStateOf<Float?>(null) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier.width(150.dp).clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = paired) { openHue(g.id) }
                            .padding(vertical = 2.dp),
                    ) {
                        Text(g.name, color = HC.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (g.anyOn) "${(g.bri * 100 / 254)}%" else "Off", color = HC.Dim, fontSize = 11.sp)
                    }
                    Slider(
                        value = drag ?: g.bri.toFloat(), onValueChange = { drag = it }, valueRange = 1f..254f,
                        onValueChangeFinished = { drag?.let { vm.hueGroup(g.id, bri = it.roundToInt()) }; drag = null },
                        colors = accentSliderColors(), modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                    Switch(checked = g.anyOn, onCheckedChange = { vm.hueGroup(g.id, on = it) }, colors = accentSwitchColors())
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(HC.Card2)
                            .border(1.dp, HC.Line, RoundedCornerShape(10.dp))
                            .clickable(enabled = paired) { openHue(g.id) },
                        contentAlignment = Alignment.Center,
                    ) { PaletteIcon() }
                }
            }
        }

        if (tab != "Hue") {
            if (tab == "All") { HorizontalDivider(color = HC.Line); SectionLabel("LUTRON CASÉTA") }
            if (vm.lutronZones.isEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(vm.lutronStatus, color = HC.Dim, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    HCButton("Settings", onClick = openSettings)
                }
            }
            // Scenes: Emergency gets a distinct red accent and asks for confirmation.
            val scenes = vm.lutronScenes.filter { it.name.equals("Emergency", true) }
            if (scenes.isNotEmpty()) {
                var confirm by remember { mutableStateOf<LutronScene?>(null) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    scenes.forEach { sc ->
                        if (sc.name.equals("Emergency", true)) EmergencyButton(sc.name, enabled = vm.lutronConnected) { confirm = sc }
                        else HCButton(sc.name, enabled = vm.lutronConnected) { vm.lutronScene(sc) }
                    }
                }
                confirm?.let { sc ->
                    AlertDialog(
                        onDismissRequest = { confirm = null },
                        containerColor = HC.Card,
                        title = { Text("Run ${sc.name}?", color = HC.Text) },
                        text = { Text("This triggers the Lutron ${sc.name} scene on the Caséta hub.", color = HC.Dim) },
                        confirmButton = { TextButton(onClick = { vm.lutronScene(sc); confirm = null }) { Text("Run ${sc.name}", color = HC.Bad) } },
                        dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel", color = HC.Dim) } },
                    )
                }
            }
            vm.lutronZones.forEach { z -> LutronRow(vm, z) }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, color = HC.Faint, fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun EmergencyButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(12.dp)).background(HC.Bad.copy(alpha = 0.14f)).border(1.dp, HC.Bad, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
    ) { Text("⚠ $label", color = if (enabled) HC.Bad else HC.Faint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun LutronRow(vm: HomeViewModel, z: LutronZone) {
    val a = LocalAccent.current
    var drag by remember(z.id) { mutableStateOf<Float?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(150.dp)) {
            Text(z.name, color = HC.Text, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    !z.isOn -> "Off"
                    z.dimmer -> "${(drag ?: z.level.toFloat()).roundToInt()}%"
                    else -> "On"
                },
                color = if (z.isOn) a.text else HC.Dim, fontSize = 11.sp,
            )
        }
        if (z.dimmer) {
            Slider(
                value = drag ?: z.level.toFloat(), onValueChange = { drag = it }, valueRange = 0f..100f,
                onValueChangeFinished = { drag?.let { vm.lutronLevel(z, it.roundToInt()) }; drag = null },
                colors = accentSliderColors(), modifier = Modifier.weight(1f).padding(horizontal = 8.dp), enabled = vm.lutronConnected,
            )
        } else {
            Spacer(Modifier.weight(1f))
            Text(if (z.name.contains("Fan", true)) "Fan · switch" else "Switch", color = HC.Faint, fontSize = 11.sp, modifier = Modifier.padding(end = 10.dp))
        }
        Switch(checked = z.isOn, onCheckedChange = { vm.lutronLevel(z, if (it) 100 else 0) }, colors = accentSwitchColors(), enabled = vm.lutronConnected)
    }
}

@Composable
fun HomeStatusCard(vm: HomeViewModel, openSettings: () -> Unit) {
    val uri = LocalUriHandler.current
    val c = vm.config
    val tiles = listOf(
        Triple("Nest Thermostat", "Climate", c.nestLink),
        Triple("Hearth Calendar", "Family", c.hearthLink),
        Triple("LG Washer", "Laundry", c.washerLink),
        Triple("Water Heater", "Utilities", c.waterHeaterLink),
    )
    HCCard("Climate & Home Status", subtitle = "Linkable tiles · no data is shown until connected") {
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { (name, cat, link) ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(HC.Card2).border(1.dp, HC.Line, RoundedCornerShape(14.dp))
                            .clickable {
                                if (link.isBlank()) openSettings() else runCatching { uri.openUri(link) }.onFailure { vm.toast("Couldn't open link") }
                            }.padding(12.dp),
                    ) {
                        Text(cat.uppercase(), color = HC.Faint, fontSize = 10.sp, letterSpacing = 1.sp)
                        Text(name, color = HC.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(if (link.isBlank()) null else true)
                            Spacer(Modifier.width(6.dp))
                            Text(if (link.isBlank()) "Not linked · Settings" else "Linked · tap to open", color = HC.Dim, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
        val checks = vm.lanChecks
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Home LAN", color = HC.Text, fontSize = 13.sp)
                Text(
                    if (checks.isEmpty()) "Not tested yet" else "${checks.count { it.ok == true }}/${checks.size} reachable",
                    color = HC.Dim, fontSize = 11.sp,
                )
            }
            HCButton("Test Home LAN") { vm.testLan() }
        }
    }
}

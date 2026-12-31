package com.homecommand.dashboard

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Small palette glyph drawn with the accent color (no icon dependency). */
@Composable
fun PaletteIcon(modifier: Modifier = Modifier, tint: Color = LocalAccent.current.color) {
    Canvas(modifier.size(22.dp)) {
        val w = size.minDimension
        drawCircle(tint, radius = w * 0.46f, style = Stroke(width = w * 0.09f))
        val dots = listOf(
            Offset(0.36f, 0.32f), Offset(0.62f, 0.30f), Offset(0.72f, 0.52f), Offset(0.50f, 0.68f),
        )
        dots.forEach { drawCircle(tint, radius = w * 0.075f, center = Offset(it.x * size.width, it.y * size.height)) }
        drawCircle(tint, radius = w * 0.11f, center = Offset(0.33f * size.width, 0.62f * size.height), style = Stroke(width = w * 0.06f))
    }
}

private data class Swatch(val name: String, val color: Color, val hue: Int? = null, val sat: Int? = null, val ct: Int? = null)

private val SWATCHES = listOf(
    Swatch("Warm", Color(0xFFFFB46B), ct = 454),
    Swatch("Daylight", Color(0xFFE8F1FF), ct = 233),
    Swatch("Red", Color(0xFFE02020), hue = 0, sat = 254),
    Swatch("Orange", Color(0xFFFF7A1A), hue = 5461, sat = 254),
    Swatch("Gold", Color(0xFFD4AF37), hue = 9102, sat = 230),
    Swatch("Celtics Green", Color(0xFF007A33), hue = 23665, sat = 254),
    Swatch("Ice Blue", Color(0xFF38BDF8), hue = 45200, sat = 197),
    Swatch("Deep Blue", Color(0xFF1D4ED8), hue = 43690, sat = 254),
    Swatch("Purple", Color(0xFF8B5CF6), hue = 48060, sat = 200),
    Swatch("Pink", Color(0xFFEC4899), hue = 58250, sat = 200),
)

private fun kelvinToMired(k: Float): Int = (1_000_000f / k).roundToInt().coerceIn(153, 500)
private fun miredToKelvin(ct: Int): Int = (1_000_000f / ct.coerceIn(153, 500)).roundToInt()

/** Sends at most once per [intervalMs] while dragging, and always sends the final value. */
private class ThrottledSender(private val intervalMs: Long = 120L) {
    var lastSent = 0L
    var pending: Job? = null
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HueControlSheet(vm: HomeViewModel, groupId: String, onClose: () -> Unit) {
    val group = vm.hueGroups.firstOrNull { it.id == groupId }
    val a = LocalAccent.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.94f)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF121216))
                .border(1.dp, HC.Line, RoundedCornerShape(22.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (group == null) {
                Text("This Hue room is no longer available.", color = HC.Text, fontSize = 15.sp)
                HCButton("Close", active = true, onClick = onClose)
                return@Column
            }
            var targetId by remember(group.id) { mutableStateOf<String?>(null) }
            val target = targetId?.let { id -> group.lights.firstOrNull { it.id == id } }
            if (targetId != null && target == null) targetId = null

            val supportsColor = target?.supportsColor ?: group.supportsColor
            val supportsCt = target?.supportsCt ?: group.supportsCt
            val isOn = target?.on ?: group.anyOn
            val bri = target?.bri ?: group.bri

            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 3.dp, height = 22.dp).background(a.color, RoundedCornerShape(2.dp)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(group.name, color = HC.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "Philips Hue · " + group.lights.size + (if (group.lights.size == 1) " light" else " lights") +
                            " · " + group.scenes.size + (if (group.scenes.size == 1) " saved scene" else " saved scenes"),
                        color = HC.Dim, fontSize = 12.sp,
                    )
                }
                Text(if (target == null) "Whole room" else target.name, color = a.text, fontSize = 13.sp, maxLines = 1)
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = isOn,
                    onCheckedChange = { vm.huePower(group.id, target?.id, it) },
                    colors = accentSwitchColors(),
                )
                Spacer(Modifier.width(14.dp))
                HCButton("Close", active = true, onClick = onClose)
            }

            // Target chips
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Whole Room", dot = if (group.anyOn) a.color else HC.Faint, active = targetId == null) { targetId = null }
                group.lights.forEach { l ->
                    Pill(
                        l.name + if (!l.reachable) " · offline" else "",
                        dot = if (l.on) a.color else HC.Faint,
                        active = targetId == l.id,
                    ) { targetId = l.id }
                }
            }

            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // Left column: color + white
                Column(
                    Modifier.weight(1.05f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(Color(0xFF1C1C22))
                        .border(1.dp, HC.Line, RoundedCornerShape(16.dp)).padding(16.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("COLOR", color = HC.Dim, fontSize = 11.sp, letterSpacing = 1.4.sp, modifier = Modifier.align(Alignment.Start))
                    HueColorWheel(
                        enabled = supportsColor,
                        hue = target?.hue ?: group.lights.firstOrNull { it.supportsColor }?.hue,
                        sat = target?.sat ?: group.lights.firstOrNull { it.supportsColor }?.sat,
                        colorMode = target?.colormode ?: group.lights.firstOrNull { it.supportsColor }?.colormode,
                        resetKey = targetId ?: "room",
                    ) { h, s -> vm.hueColor(group.id, target?.id, h, s) }
                    if (!supportsColor) {
                        Text(
                            if (supportsCt) "This light is white-only — use the temperature slider." else "This light is dimmable only — brightness and power only.",
                            color = HC.Dim, fontSize = 12.sp,
                        )
                    }
                    FlowRow(
                        Modifier.fillMaxWidth().alpha(if (supportsColor || supportsCt) 1f else 0.35f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SWATCHES.forEach { sw ->
                            val usable = if (sw.ct != null) supportsCt else supportsColor
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(62.dp)) {
                                Box(
                                    Modifier.size(40.dp).clip(CircleShape).background(sw.color)
                                        .border(1.dp, HC.Line, CircleShape)
                                        .clickable(enabled = usable) {
                                            if (sw.ct != null) vm.hueCt(group.id, target?.id, sw.ct)
                                            else vm.hueColor(group.id, target?.id, sw.hue ?: 0, sw.sat ?: 254)
                                        },
                                )
                                Text(sw.name, color = HC.Dim, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }

                    // White temperature
                    val currentCt = target?.ct ?: group.lights.firstOrNull { it.supportsCt }?.ct ?: 366
                    var ctDrag by remember(targetId, currentCt) { mutableStateOf<Float?>(null) }
                    val kelvin = ctDrag ?: miredToKelvin(currentCt).toFloat().coerceIn(2000f, 6500f)
                    Column(Modifier.fillMaxWidth().alpha(if (supportsCt) 1f else 0.35f)) {
                        Row {
                            Text("WHITE TEMPERATURE", color = HC.Dim, fontSize = 11.sp, letterSpacing = 1.4.sp, modifier = Modifier.weight(1f))
                            Text(if (supportsCt) "${kelvin.roundToInt()}K" else "—", color = HC.Text, fontSize = 12.sp)
                        }
                        Box(Modifier.fillMaxWidth().height(36.dp), contentAlignment = Alignment.Center) {
                            Box(
                                Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(8.dp).clip(RoundedCornerShape(4.dp))
                                    .background(Brush.horizontalGradient(listOf(Color(0xFFFF9A3C), Color(0xFFFFD9A8), Color(0xFFFFF6EA), Color(0xFFDCEBFF), Color(0xFFB9D8FF)))),
                            )
                            Slider(
                                value = kelvin,
                                onValueChange = { if (supportsCt) ctDrag = it },
                                onValueChangeFinished = {
                                    ctDrag?.let { vm.hueCt(group.id, target?.id, kelvinToMired(it)) }
                                },
                                valueRange = 2000f..6500f,
                                enabled = supportsCt,
                                colors = SliderDefaults.colors(
                                    thumbColor = a.color,
                                    activeTrackColor = Color.Transparent,
                                    inactiveTrackColor = Color.Transparent,
                                    disabledThumbColor = HC.Faint,
                                    disabledActiveTrackColor = Color.Transparent,
                                    disabledInactiveTrackColor = Color.Transparent,
                                ),
                            )
                        }
                        Row(Modifier.fillMaxWidth()) {
                            Text("2000K warm", color = HC.Faint, fontSize = 10.sp, modifier = Modifier.weight(1f))
                            Text("6500K cool", color = HC.Faint, fontSize = 10.sp)
                        }
                    }

                    // Brightness
                    var briDrag by remember(targetId) { mutableStateOf<Float?>(null) }
                    val briShown = briDrag ?: bri.toFloat().coerceIn(1f, 254f)
                    Column(Modifier.fillMaxWidth()) {
                        Row {
                            Text("BRIGHTNESS", color = HC.Dim, fontSize = 11.sp, letterSpacing = 1.4.sp, modifier = Modifier.weight(1f))
                            Text(if (isOn) "${(briShown * 100f / 254f).roundToInt()}%" else "Off", color = HC.Text, fontSize = 12.sp)
                        }
                        Slider(
                            value = briShown,
                            onValueChange = { briDrag = it },
                            onValueChangeFinished = { briDrag?.let { vm.hueBrightness(group.id, target?.id, it.roundToInt()) }; briDrag = null },
                            valueRange = 1f..254f,
                            colors = accentSliderColors(),
                        )
                    }
                }

                // Right column: scenes + effects
                Column(
                    Modifier.weight(0.95f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(Color(0xFF1C1C22))
                        .border(1.dp, HC.Line, RoundedCornerShape(16.dp)).padding(16.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("SAVED HUE SCENES", color = HC.Dim, fontSize = 11.sp, letterSpacing = 1.4.sp)
                    if (group.scenes.isEmpty()) {
                        Text("No scenes saved on the Bridge for this room.", color = HC.Faint, fontSize = 13.sp)
                    } else {
                        var activeScene by remember(group.id) { mutableStateOf<String?>(null) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            group.scenes.forEach { sc ->
                                HCButton(sc.name, active = activeScene == sc.id) {
                                    activeScene = sc.id
                                    vm.hueRecallScene(group.id, sc)
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Text("EFFECTS", color = HC.Dim, fontSize = 11.sp, letterSpacing = 1.4.sp)
                    val fxTargets = if (target != null) listOf(target) else group.lights
                    val candle = fxTargets.any { it.supportsCandle }
                    val fire = fxTargets.any { it.supportsFire }
                    val loop = fxTargets.any { it.supportsColor }
                    val currentFx = when {
                        fxTargets.any { it.v2Effect == "candle" } -> "candle"
                        fxTargets.any { it.v2Effect == "fire" } -> "fire"
                        fxTargets.any { it.effect == "colorloop" } -> "colorloop"
                        else -> "none"
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HCButton("Off", active = currentFx == "none") { vm.hueEffect(group.id, target?.id, "none") }
                        if (loop) HCButton("Color Loop", active = currentFx == "colorloop") { vm.hueEffect(group.id, target?.id, "colorloop") }
                        if (candle) HCButton("Candle", active = currentFx == "candle") { vm.hueEffect(group.id, target?.id, "candle") }
                        if (fire) HCButton("Fire", active = currentFx == "fire") { vm.hueEffect(group.id, target?.id, "fire") }
                    }
                    if (!candle && !fire && !loop) {
                        Text("No effects available for this light.", color = HC.Faint, fontSize = 12.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "Changes go straight to the Hue Bridge on your home network.",
                        color = HC.Faint, fontSize = 11.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun HueColorWheel(
    enabled: Boolean,
    hue: Int?,
    sat: Int?,
    colorMode: String?,
    resetKey: String,
    onColor: (hue: Int, sat: Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sender = remember { ThrottledSender(120L) }
    var thumb by remember(resetKey) { mutableStateOf<Offset?>(null) } // normalized -1..1
    var dragging by remember { mutableStateOf(false) }

    // Seed thumb from the light's current hs color when not dragging.
    LaunchedEffect(resetKey, hue, sat, colorMode) {
        if (!dragging && thumb == null && hue != null && sat != null && (colorMode == "hs" || colorMode == "xy")) {
            val ang = hue / 65535f * 2f * PI.toFloat()
            val r = sat / 254f
            thumb = Offset(cos(ang) * r, sin(ang) * r)
        }
    }

    fun emit(p: Offset, force: Boolean) {
        val r = sqrt(p.x * p.x + p.y * p.y).coerceIn(0f, 1f)
        var ang = atan2(p.y, p.x)
        if (ang < 0) ang += 2f * PI.toFloat()
        val h = (ang / (2f * PI.toFloat()) * 65535f).roundToInt().coerceIn(0, 65535)
        val s = (r * 254f).roundToInt().coerceIn(0, 254)
        val now = SystemClock.uptimeMillis()
        sender.pending?.cancel()
        if (force || now - sender.lastSent >= 120L) {
            sender.lastSent = now
            onColor(h, s)
        } else {
            sender.pending = scope.launch {
                delay(120L - (now - sender.lastSent))
                sender.lastSent = SystemClock.uptimeMillis()
                onColor(h, s)
            }
        }
    }

    Box(
        Modifier.size(230.dp).alpha(if (enabled) 1f else 0.28f)
            .pointerInput(enabled, resetKey) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val radius = min(size.width, size.height) / 2f
                    val center = Offset(size.width / 2f, size.height / 2f)
                    fun norm(pos: Offset): Offset {
                        val d = pos - center
                        val len = sqrt(d.x * d.x + d.y * d.y)
                        val c = if (len > radius && len > 0f) d * (radius / len) else d
                        return Offset(c.x / radius, c.y / radius)
                    }
                    dragging = true
                    var p = norm(down.position)
                    thumb = p
                    emit(p, false)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        change.consume()
                        p = norm(change.position)
                        thumb = p
                        emit(p, false)
                    }
                    dragging = false
                    emit(p, true)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val spectrum = listOf(
                Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red,
            )
            drawCircle(Brush.sweepGradient(spectrum, center), radius = radius, center = center)
            drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f)), center = center, radius = radius), radius = radius, center = center)
            drawCircle(Color(0xFF2A2A33), radius = radius, center = center, style = Stroke(width = 2f))
            thumb?.let { t ->
                val pos = Offset(center.x + t.x * radius, center.y + t.y * radius)
                val r = sqrt(t.x * t.x + t.y * t.y).coerceIn(0f, 1f)
                var ang = atan2(t.y, t.x)
                if (ang < 0) ang += 2f * PI.toFloat()
                val c = Color.hsv(ang / (2f * PI.toFloat()) * 360f, r, 1f)
                drawCircle(Color.Black.copy(alpha = 0.55f), radius = 15f, center = pos)
                drawCircle(c, radius = 12f, center = pos)
                drawCircle(Color.White, radius = 12f, center = pos, style = Stroke(width = 3f))
            }
        }
    }
}

package com.homecommand.dashboard

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.net.Uri
import android.util.Log
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

val ET: ZoneId = ZoneId.of("America/New_York")

@Composable
fun CameraPanel(vm: HomeViewModel, modifier: Modifier, onExpand: (Int) -> Unit) {
    val a = LocalAccent.current
    val cams = vm.cameras()
    if (cams.isEmpty()) return
    val fIdx = ((vm.featured % cams.size) + cams.size) % cams.size
    val featured = cams[fIdx]
    val others = cams.filterIndexed { i, _ -> i != fIdx }
    val strip = if (others.isEmpty()) emptyList() else (0 until minOf(3, others.size)).map {
        others[(((vm.stripOffset + it) % others.size) + others.size) % others.size]
    }

    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(HC.Card).border(1.dp, HC.Line, RoundedCornerShape(18.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 3.dp, height = 16.dp).background(a.color, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("UNIFI PROTECT", color = HC.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp)
                Text(vm.protectStatus, color = HC.Dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Pill("${cams.size} cams")
            Spacer(Modifier.width(8.dp))
            HCButton("◀") { vm.stripOffset -= 1 }
            Spacer(Modifier.width(6.dp))
            HCButton("▶") { vm.stripOffset += 1 }
        }
        CameraTile(featured, vm.sourceFor(featured, hq = true), Modifier.fillMaxWidth().weight(1f), big = true) { onExpand(fIdx) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            strip.forEachIndexed { index, cam ->
                CameraTile(cam, vm.sourceFor(cam, hq = false), Modifier.weight(1f).aspectRatio(16f / 9f), big = false,
                    startDelayMs = (index + 1) * 400L) {
                    vm.featured = cams.indexOf(cam)
                }
            }
            repeat(3 - strip.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
fun CameraTile(cam: Cam, source: CamSource, modifier: Modifier, big: Boolean, fullscreen: Boolean = false, startDelayMs: Long = 0L, onClick: () -> Unit) {
    val a = LocalAccent.current
    var fellBack by remember(source) { mutableStateOf(false) }
    // Muted by default so the grid's cameras never overlap; one tile can be listened to at a time.
    val audibleUrl = CameraAudio.audibleUrl
    Box(
        modifier.clip(RoundedCornerShape(14.dp)).background(HC.Video).border(1.dp, HC.Line, RoundedCornerShape(14.dp)).clickable(onClick = onClick),
    ) {
        when (source) {
            is CamSource.Live -> key(source.url) {
                RtspPlayer(source.url, source.fallback, if (big) 1500L else 4000L, Modifier.fillMaxSize(), audible = audibleUrl == source.url, startDelayMs = startDelayMs) { fellBack = it }
            }
            is CamSource.Snapshot -> key(source.url) { SnapshotView(source, if (big) 1500L else 4000L, Modifier.fillMaxSize()) }
            CamSource.Demo -> DemoTile(cam, big, Modifier.fillMaxSize())
        }
        Row(
            Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xB3090A0D)).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (cam.online) a.color else HC.Warn))
            Spacer(Modifier.width(6.dp))
            Text(cam.name, color = HC.Text, fontSize = if (big) 14.sp else 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val isLive = source is CamSource.Live && !fellBack
        val badge = when { source is CamSource.Demo -> "DEMO"; isLive -> "LIVE"; else -> "SNAPSHOT" }
        Text(
            badge,
            Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(6.dp))
                .background(if (isLive) a.color else Color(0xB3090A0D)).padding(horizontal = 7.dp, vertical = 3.dp),
            color = if (isLive) a.onAccent else HC.Dim, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
        )
        if (isLive && source is CamSource.Live) {
            val liveUrl = source.url
            val listening = audibleUrl == liveUrl
            Text(
                if (listening) "🔊" else "🔇",
                Modifier.align(Alignment.BottomEnd)
                    // Fullscreen draws edge-to-edge under the system bars, so lift the speaker above the nav bar.
                    .then(if (fullscreen) Modifier.navigationBarsPadding() else Modifier)
                    .padding(if (fullscreen) 20.dp else 8.dp).clip(CircleShape)
                    .background(if (listening) a.color else Color(0xB3090A0D))
                    .clickable { CameraAudio.audibleUrl = if (listening) null else liveUrl }
                    .padding(horizontal = if (big) 10.dp else 7.dp, vertical = if (big) 6.dp else 3.dp),
                fontSize = if (big) 18.sp else 13.sp,
            )
        }
    }
}

/** Which live camera tile (by RTSP url) is currently unmuted. Null = every tile muted. */
object CameraAudio {
    var audibleUrl by mutableStateOf<String?>(null)
}

/** One LibVLC engine shared by every camera tile. */
private object VlcEngine {
    @Volatile private var instance: LibVLC? = null
    fun get(ctx: android.content.Context): LibVLC = instance ?: synchronized(this) {
        instance ?: LibVLC(
            ctx.applicationContext,
            arrayListOf(
                "--rtsp-tcp",
                "--network-caching=300",
                "--live-caching=300",
                "--no-osd",
                "--no-video-title-show",
                "--no-spu",
                "--verbose=2",
            ),
        ).also { instance = it }
    }
}

private const val VLC_TAG = "HomeCommandVlc"

/** Opus (trackID=1) decodes but every buffer is dropped by LibVLC 3.x on this Protect stream
 *  ("Could not convert timestamp ... for Opus"), so stay on the AAC track, which plays. */
private const val SELECT_OPUS = false

/**
 * Protect advertises two audio tracks per stream: AAC (mpeg4-generic, trackID=0) and Opus (trackID=1).
 * LibVLC picks the first one (AAC) by default, and on this tablet the AAC buffers were being dropped
 * ("Timestamp conversion failed" / "discarded audio buffer"). Prefer the Opus track when present.
 */
private fun logAudioTracks(player: MediaPlayer, tag: String) {
    val tracks = player.audioTracks ?: return
    val desc = tracks.joinToString { it.id.toString() + ":" + it.name }
    val real = tracks.filter { it.id >= 0 }
    // LibVLC labels them just "Track 1"/"Track 2"; match "opus" if present, otherwise, when Protect
    // offers both AAC (trackID=0, listed first) and Opus (trackID=1), take the last audio track.
    val opus = real.firstOrNull { it.name?.contains("opus", ignoreCase = true) == true }
        ?: if (real.size >= 2) real.last() else null
    val current = player.audioTrack
    if (opus != null && opus.id != current && SELECT_OPUS) {
        val ok = player.setAudioTrack(opus.id)
        Log.i(VLC_TAG, "[$tag] audio tracks [$desc] current=$current -> opus id=" + opus.id + " ok=$ok now=" + player.audioTrack)
    } else {
        Log.i(VLC_TAG, "[$tag] audio tracks [$desc] current=$current")
    }
}

/**
 * Live RTSP via LibVLC. Media3's RTSP stack crashes on UniFi Protect's Opus audio track
 * (RtpOpusReader "ID Header missing"), which dropped tiles to snapshots. LibVLC decodes
 * Protect's H.264 video (hardware) and Opus audio natively, so audio stays available for
 * the baby-monitor cameras and doorbell; each tile starts muted and the speaker button unmutes it.
 */
@Composable
fun RtspPlayer(
    url: String,
    fallback: CamSource.Snapshot?,
    snapshotIntervalMs: Long,
    modifier: Modifier,
    audible: Boolean = false,
    startDelayMs: Long = 0L,
    onFallback: (Boolean) -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember(url) { mutableStateOf("Connecting…") }
    var ready by remember(url) { mutableStateOf(false) }
    var failures by remember(url) { mutableIntStateOf(0) }
    // Give up on RTSP after the first attempt plus 1 retry, then show snapshots instead of a black "Reconnecting…" box.
    var useFallback by remember(url) { mutableStateOf(false) }
    val player = remember(url) { MediaPlayer(VlcEngine.get(ctx)) }
    val layoutRef = remember(url) { arrayOfNulls<VLCVideoLayout>(1) }
    // False while the app is in the background: the stream is stopped and failures are ignored until resume.
    var foreground by remember(url) { mutableStateOf(true) }
    val foregroundNow = rememberUpdatedState(foreground)
    val audibleNow = rememberUpdatedState(audible)
    val tag = remember(url) { url.substringAfterLast('/').take(6) }

    val disposed = remember(url) { booleanArrayOf(false) }
    val pendingStart = remember(url) { arrayOfNulls<Job>(1) }
    val initialDelay = remember(url) { startDelayMs }

    fun startStream() {
        if (disposed[0]) return
        val media = Media(VlcEngine.get(ctx), Uri.parse(url))
        media.setHWDecoderEnabled(true, false)
        media.addOption(":rtsp-tcp")
        media.addOption(":network-caching=300")
        media.addOption(":live-caching=300")
        media.addOption(":no-audio-time-stretch")
        player.media = media
        media.release()
        player.volume = if (audibleNow.value) 100 else 0
        player.play()
    }

    // Stagger simultaneous starts to reduce the initial load on the tablet and Protect.
    fun scheduleStart(waitMs: Long, stopFirst: Boolean) {
        pendingStart[0]?.cancel()
        pendingStart[0] = null
        if (waitMs <= 0L) {
            if (stopFirst) runCatching { player.stop() }
            startStream()
        } else {
            pendingStart[0] = scope.launch {
                delay(waitMs)
                pendingStart[0] = null
                if (!disposed[0] && foregroundNow.value && !useFallback) {
                    if (stopFirst) runCatching { player.stop() }
                    startStream()
                }
            }
        }
    }

    fun cancelPendingStart() {
        pendingStart[0]?.cancel()
        pendingStart[0] = null
    }

    fun giveUpOrRetry() {
        if (disposed[0] || !foregroundNow.value || useFallback) return
        // Count only one failure per attempt if the player reports several errors together.
        if (failures > 0 && pendingStart[0]?.isActive == true) return
        failures += 1
        Log.w(VLC_TAG, "[" + tag + "] Live playback attempt failed (" + failures + ")")
        if (fallback != null && failures >= 3) {
            Log.w(VLC_TAG, "[" + tag + "] Falling back to SNAPSHOT")
            useFallback = true
        } else {
            status = "Reconnecting…"
            scheduleStart(3000L, stopFirst = true)
        }
    }

    DisposableEffect(player) {
        player.setEventListener { e ->
            when (e.type) {
                MediaPlayer.Event.Playing -> {
                    logAudioTracks(player, tag)
                    Log.i(VLC_TAG, "[$tag] Playing")
                    status = ""; ready = true; failures = 0
                }
                MediaPlayer.Event.Vout -> Log.i(VLC_TAG, "[$tag] Vout count=" + e.voutCount)
                MediaPlayer.Event.ESAdded -> Log.i(VLC_TAG, "[$tag] ESAdded type=" + e.esChangedType)
                MediaPlayer.Event.EncounteredError -> {
                    Log.w(VLC_TAG, "[$tag] EncounteredError")
                    ready = false
                    giveUpOrRetry()
                }
                MediaPlayer.Event.EndReached -> {
                    Log.w(VLC_TAG, "[$tag] EndReached")
                    ready = false
                    giveUpOrRetry()
                }
            }
        }
        onDispose {
            disposed[0] = true
            cancelPendingStart()
            layoutRef[0] = null
            player.setEventListener(null)
            player.stop()
            player.detachViews()
            player.release()
        }
    }
    LaunchedEffect(audible) {
        player.volume = if (audible) 100 else 0
        Log.i(VLC_TAG, "[$tag] volume=" + player.volume)
    }
    // Background/foreground: stop LibVLC on ON_PAUSE and restart LIVE immediately on ON_RESUME, so returning
    // to Home Command never leaves a tile stuck on the snapshot fallback or a frozen frame.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, player) {
        var paused = false
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> {
                    paused = true
                    foreground = false
                    cancelPendingStart()
                    runCatching { player.stop() }
                    Log.i(VLC_TAG, "[$tag] ON_PAUSE: LibVLC stopped")
                }
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    if (paused) {
                        paused = false
                        failures = 0
                        ready = false
                        status = "Connecting…"
                        val wasFallback = useFallback
                        useFallback = false
                        foreground = true
                        if (!wasFallback) {
                            layoutRef[0]?.let { l ->
                                runCatching { player.detachViews() }
                                runCatching { player.attachViews(l, null, false, true) }
                            }
                            scheduleStart(initialDelay, stopFirst = true)
                        }
                        // If it was on snapshots, clearing useFallback recomposes the video view, which starts the stream.
                        Log.i(VLC_TAG, "[$tag] ON_RESUME: restarting LIVE (wasFallback=$wasFallback)")
                    }
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Watchdog: give slower cameras more time when several streams start together.
    LaunchedEffect(url, failures, useFallback, foreground) {
        if (useFallback || !foreground) return@LaunchedEffect
        delay(25_000L + initialDelay + if (failures > 0) 3000L else 0L)
        if (!ready && !useFallback) {
            Log.w(VLC_TAG, "[" + tag + "] Startup timeout")
            giveUpOrRetry()
        }
    }
    // While on snapshots, retry RTSP every 60 s in case the stream comes back.
    LaunchedEffect(url, useFallback, foreground) {
        onFallback(useFallback)
        if (useFallback && foreground) {
            cancelPendingStart()
            player.stop()
            delay(60_000)
            failures = 0; ready = false; status = "Connecting…"
            useFallback = false
            // The recreated video view attaches the player and starts a clean stream.
        }
    }
    Box(modifier) {
        if (useFallback && fallback != null) {
            SnapshotView(fallback, snapshotIntervalMs, Modifier.fillMaxSize())
        } else {
            AndroidView(
                factory = { c ->
                    VLCVideoLayout(c).also { layout ->
                        layoutRef[0] = layout
                        // textureView = true so the video clips inside the rounded tile and draws under the overlays.
                        player.attachViews(layout, null, false, true)
                        scheduleStart(initialDelay, stopFirst = false)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (status.isNotEmpty()) Text(status, Modifier.align(Alignment.Center), color = HC.Dim, fontSize = 12.sp)
        }
    }
}

@Composable
fun SnapshotView(src: CamSource.Snapshot, intervalMs: Long, modifier: Modifier) {
    var img by remember(src.url) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(src.url) { mutableStateOf(false) }
    LaunchedEffect(src.url) {
        // Most home cameras reject highQuality=true ("Camera does not support full HD snapshot", HTTP 400),
        // so fall back to the standard snapshot, which every connected camera returns.
        val lowUrl = src.url.replace("highQuality=true", "highQuality=false")
        var preferLow = !src.url.contains("highQuality=true")
        while (true) {
            var bytes = Net.getBytes(if (preferLow) lowUrl else src.url, src.headers)
            if ((bytes == null || !isJpeg(bytes)) && !preferLow) {
                preferLow = true
                bytes = Net.getBytes(lowUrl, src.headers)
            }
            val bmp = bytes?.takeIf { isJpeg(it) }?.let {
                withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
            }
            if (bmp != null) { img = bmp; failed = false } else failed = true
            delay(if (bmp != null) intervalMs else 5000L)
        }
    }
    Box(modifier) {
        val i = img
        if (i != null) Image(i, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (i == null) Text(if (failed) "Snapshot unavailable — retrying" else "Loading snapshot…", Modifier.align(Alignment.Center), color = HC.Dim, fontSize = 12.sp)
        else if (failed) Text(
            "Reconnecting…",
            Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xB3090A0D)).padding(horizontal = 6.dp, vertical = 2.dp),
            color = HC.Dim, fontSize = 10.sp,
        )
    }
}

private fun isJpeg(b: ByteArray): Boolean = b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()

/** Honest offline preview: clearly labeled DEMO, no fake video. */
@Composable
fun DemoTile(cam: Cam, big: Boolean, modifier: Modifier) {
    val a = LocalAccent.current
    val now by produceState(ZonedDateTime.now(ET)) { while (true) { value = ZonedDateTime.now(ET); delay(1000) } }
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.radialGradient(listOf(Color(0xFF151922), HC.Video), center = Offset(size.width * 0.5f, size.height * 0.45f), radius = size.maxDimension * 0.7f))
            val step = size.width / 12f
            var x = step
            while (x < size.width) { drawLine(Color(0x0FFFFFFF), Offset(x, 0f), Offset(x, size.height)); x += step }
            var y = step
            while (y < size.height) { drawLine(Color(0x0FFFFFFF), Offset(0f, y), Offset(size.width, y)); y += step }
            val c = Offset(size.width / 2, size.height / 2); val r = size.minDimension * 0.08f
            drawCircle(a.color.copy(alpha = 0.55f), r, c, style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
            drawCircle(a.color.copy(alpha = 0.25f), r * 2f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
        }
        Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
            Text(cam.model, color = HC.Dim, fontSize = if (big) 12.sp else 9.sp)
            if (big) Text("Offline preview · live video appears on home Wi-Fi once Protect is linked in Settings", color = HC.Faint, fontSize = 11.sp)
        }
        Text(
            now.format(DateTimeFormatter.ofPattern("HH:mm:ss")) + " ET",
            Modifier.align(Alignment.BottomEnd).padding(10.dp), color = HC.Faint, fontSize = if (big) 12.sp else 9.sp,
        )
    }
}

@Composable
fun CameraFullscreen(vm: HomeViewModel, startIndex: Int, onClose: () -> Unit) {
    var idx by remember { mutableStateOf(startIndex) }
    val cams = vm.cameras()
    if (cams.isEmpty()) { onClose(); return }
    val i = ((idx % cams.size) + cams.size) % cams.size
    val cam = cams[i]
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            CameraTile(cam, vm.sourceFor(cam, hq = true), Modifier.fillMaxSize(), big = true, fullscreen = true) {}
            Row(
                Modifier.align(Alignment.BottomCenter).padding(20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                HCButton("◀  Prev") { idx = i - 1 }
                Pill("${i + 1} / ${cams.size}  ·  ${cam.name}")
                HCButton("Next  ▶") { idx = i + 1 }
                HCButton("Pin as main") { vm.featured = i; onClose() }
                HCButton("✕  Close", active = true) { onClose() }
            }
        }
    }
}

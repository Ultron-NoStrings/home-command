package com.homecommand.dashboard

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.json.JSONObject

/** A camera slot on the dashboard. */
data class Cam(val name: String, val protectId: String?, val online: Boolean, val model: String)

sealed class CamSource {
    /** [fallback] is the snapshot source shown if the RTSP stream can't play. */
    data class Live(val url: String, val fallback: Snapshot? = null) : CamSource()
    data class Snapshot(val url: String, val headers: Map<String, String>) : CamSource()
    object Demo : CamSource()
}

/** Demo camera list with generic names. Shown as offline/demo tiles until a local Protect key is set. */
val HOME_CAMS = listOf(
    Cam("Front Door", null, true, "G4 Doorbell Pro"),
    Cam("Driveway", null, true, "G5 Turret Ultra"),
    Cam("Backyard", null, true, "G4 Pro"),
    Cam("Side Yard", null, true, "G5 Turret Ultra"),
    Cam("Garage", null, true, "G5 Turret Ultra"),
    Cam("Living Room", null, true, "G3 Instant"),
    Cam("Nursery", null, true, "G3 Instant"),
    Cam("Office", null, true, "G3 Instant"),
    Cam("Studio", null, true, "G3 Instant"),
    Cam("Basement", null, false, "G3 Instant"),
)

/** Harmony activity ids whose start should also wake the LG TV (defaults match the placeholder activities in Config). */
val LG_WAKE_ACTIVITIES = setOf("10000001", "10000002", "10000003")

data class LanCheck(val label: String, val target: String, val ok: Boolean?)

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    var config by mutableStateOf(Prefs.load(app)); private set

    var protectCams by mutableStateOf<List<ProtectCam>>(emptyList()); private set
    var streams by mutableStateOf<Map<String, Map<String, String>>>(emptyMap()); private set
    var protectStatus by mutableStateOf("Not configured"); private set

    var hueGroups by mutableStateOf<List<HueGroup>>(emptyList()); private set
    var hueStatus by mutableStateOf("Not paired"); private set
    var pairing by mutableStateOf<String?>(null); private set

    // Lutron Caséta (native LEAP)
    val lutron = LutronLeapClient(app.applicationContext)
    private var lutronLifecycleJob: Job? = null
    private val lutronCommandMutex = Mutex()

    /** Keep start and host-change operations ordered while performing them entirely on IO. */
    private fun scheduleLutronLifecycle(action: () -> Unit) {
        val previous = lutronLifecycleJob
        lutronLifecycleJob = viewModelScope.launch {
            previous?.join()
            withContext(Dispatchers.IO) { action() }
        }
    }
    var lutronZones by mutableStateOf<List<LutronZone>>(emptyList()); private set
    var lutronScenes by mutableStateOf<List<LutronScene>>(emptyList()); private set
    var lutronStatus by mutableStateOf("Connecting…"); private set
    var lutronConnected by mutableStateOf(false); private set

    var denon by mutableStateOf<DenonStatus?>(null); private set
    var harmonyActivity by mutableStateOf<String?>(null); private set
    // LG C9 TV (webOS over LAN + Wake-on-LAN)
    val lgTv = LgWebOsClient()
    /** null = not checked yet; true = webOS reachable on :3000 (on); false = standby/unreachable. */
    var lgOnline by mutableStateOf<Boolean?>(null); private set
    var weather by mutableStateOf<Weather?>(null); private set
    var lanChecks by mutableStateOf<List<LanCheck>>(emptyList()); private set
    var message by mutableStateOf<String?>(null)
    /** Inline status shown inside the Settings → UniFi Protect card (toasts render behind the Settings dialog). */
    var protectAction by mutableStateOf<String?>(null)

    var featured by mutableStateOf(0)
    var stripOffset by mutableStateOf(0)

    private val protectRefreshMutex = Mutex()
    private var protectStreamSource: Pair<String, String>? = null

    init {
        viewModelScope.launch { while (true) { WeatherApi.local()?.let { weather = it }; delay(15 * 60_000L) } }
        viewModelScope.launch {
            var quickRetries = 0
            while (true) {
                refreshProtect()
                val incomplete = protectCams.isEmpty() || protectCams.any { cam ->
                    val s = streams[cam.id].orEmpty()
                    cam.online && listOf("high", "medium", "low").none { s.containsKey(it) }
                }
                if (config.protectApiKey.isNotBlank() && incomplete && quickRetries < 3) {
                    quickRetries++
                    delay(20_000L)
                } else {
                    quickRetries = 0
                    delay(5 * 60_000L)
                }
            }
        }
        viewModelScope.launch { while (true) { refreshDenon(); delay(5_000L) } }
        viewModelScope.launch { while (true) { refreshHue(); delay(8_000L) } }
        viewModelScope.launch { while (true) { refreshHarmony(); delay(20_000L) } }
        viewModelScope.launch { while (true) { refreshLg(); delay(6_000L) } }
        val initialLutronHost = config.lutronHost
        scheduleLutronLifecycle { lutron.start(initialLutronHost) }
        viewModelScope.launch { lutron.zones.collect { lutronZones = it } }
        viewModelScope.launch { lutron.scenes.collect { lutronScenes = it } }
        viewModelScope.launch { lutron.status.collect { lutronStatus = it } }
        viewModelScope.launch { lutron.connected.collect { lutronConnected = it } }
        viewModelScope.launch {
            while (true) {
                val s = config.autoCycleSec
                if (s >= 5) { delay(s * 1000L); stripOffset += 1 } else delay(2000L)
            }
        }
    }

    fun update(c: Config) {
        val old = config
        config = c
        Prefs.save(getApplication(), c)
        if (old.protectApiKey != c.protectApiKey || old.udmHost != c.udmHost) viewModelScope.launch { refreshProtect() }
        if (old.hueKey != c.hueKey || old.hueHost != c.hueHost) viewModelScope.launch { refreshHue() }
        if (old.lutronHost != c.lutronHost) scheduleLutronLifecycle { lutron.start(c.lutronHost) }
    }

    fun setTheme(id: String) = update(config.copy(theme = id))
    fun toast(m: String) { message = m }

    // ---------- cameras ----------
    fun cameras(): List<Cam> {
        val base = if (protectCams.isNotEmpty()) protectCams.map { Cam(it.name, it.id, it.online, it.model) } else HOME_CAMS
        val order = parseList(config.primaryCams).map { it.lowercase() }
        return base.sortedWith(compareBy<Cam> { val i = order.indexOf(it.name.lowercase()); if (i < 0) 999 else i }.thenBy { !it.online })
    }

    fun sourceFor(cam: Cam, hq: Boolean): CamSource {
        val override = parsePairs(config.rtspOverrides).firstOrNull { it.first.equals(cam.name, true) }?.second
        val key = config.protectApiKey
        val id = cam.protectId
        if (override != null) {
            val fb = if (key.isNotBlank() && id != null) CamSource.Snapshot(Protect.snapshotUrl(config.udmHost, id, hq), Protect.headers(key)) else null
            return CamSource.Live(Protect.playable(override), fb)
        }
        if (key.isBlank() || id == null) return CamSource.Demo
        val snap = CamSource.Snapshot(Protect.snapshotUrl(config.udmHost, id, hq), Protect.headers(key))
        if (!config.preferSnapshots) {
            val s = streams[id].orEmpty()
            val url = if (hq) (s["high"] ?: s["medium"] ?: s["low"]) else (s["low"] ?: s["medium"] ?: s["high"])
            if (url != null) return CamSource.Live(Protect.playable(url), snap)
        }
        return snap
    }

    private suspend fun fetchProtectStreams(c: Config, cam: ProtectCam): Map<String, String> = try {
        Protect.streams(c.udmHost, c.protectApiKey, cam.id)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyMap()
    }

    suspend fun refreshProtect() = protectRefreshMutex.withLock {
        val c = config
        if (c.protectApiKey.isBlank()) { protectStatus = "Demo tiles — add a local Protect API key in Settings"; return@withLock }
        try {
            val cams = try {
                Protect.cameras(c.udmHost, c.protectApiKey)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e.message?.contains("rejected") == true) throw e
                delay(750)
                Protect.cameras(c.udmHost, c.protectApiKey)
            }
            val source = c.udmHost to c.protectApiKey
            if (protectStreamSource != null && protectStreamSource != source) streams = emptyMap()
            protectStreamSource = source
            protectCams = cams

            // Fetch primary cameras first and limit the load on the Dream Machine.
            val order = parseList(config.primaryCams).map { it.lowercase() }
            val ordered = cams.sortedWith(
                compareBy<ProtectCam> { val i = order.indexOf(it.name.lowercase()); if (i < 0) 999 else i }
                    .thenBy { !it.online }
            )
            val permits = Semaphore(2)

            suspend fun fetchAll(targets: List<ProtectCam>, retry: Boolean): Set<String> {
                val failed = mutableSetOf<String>()
                coroutineScope {
                    targets.map { cam ->
                        async {
                            permits.withPermit {
                                val fetched = fetchProtectStreams(c, cam)
                                val previous = streams[cam.id].orEmpty()
                                // Preserve known URLs when a transient response is empty or incomplete.
                                val merged = previous + fetched
                                if (cam.id !in streams || merged != previous) streams = streams + (cam.id to merged)
                                if (fetched.isEmpty()) {
                                    failed += cam.id
                                    if (retry) {
                                        val note = if (previous.isNotEmpty()) "keeping previous stream" else "no previous stream"
                                        android.util.Log.w("HomeCommandProtect", cam.name + ": no RTSP URLs after retry; " + note)
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                }
                return failed
            }

            val failed = fetchAll(ordered, retry = false)
            if (failed.isNotEmpty()) {
                delay(750)
                fetchAll(ordered.filter { it.id in failed }, retry = true)
            }
            val ids = cams.map { it.id }.toSet()
            if (streams.keys.any { it !in ids }) streams = streams.filterKeys { it in ids }
            val live = streams.values.count { it.isNotEmpty() }
            protectStatus = cams.size.toString() + " cameras · " + live + " with RTSP · " + (cams.size - live) + " snapshot"
            android.util.Log.i("HomeCommandProtect", protectStatus)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            protectStatus = e.message ?: "Protect unreachable"
            android.util.Log.w("HomeCommandProtect", "Refresh failed: " + e.javaClass.simpleName)
        }
    }

    fun enableAllStreams() = viewModelScope.launch {
        val c = config
        protectAction = "Enabling RTSPS streams…"
        if (c.protectApiKey.isBlank()) { protectAction = "Add the local Protect API key first"; toast(protectAction!!); return@launch }
        if (protectCams.isEmpty()) refreshProtect()
        if (protectCams.isEmpty()) { protectAction = "Couldn't fetch cameras: $protectStatus"; toast(protectAction!!); return@launch }
        val targets = protectCams.filter { it.online }
        val ok = targets.map { cam -> async { Protect.enableStreams(c.udmHost, c.protectApiKey, cam.id) } }.awaitAll().count { it }
        refreshProtect()
        val live = streams.values.count { it.isNotEmpty() }
        protectAction = "RTSPS enabled on $ok of ${targets.size} connected cameras · $live now streaming-ready"
        toast(protectAction!!)
    }

    fun fetchCamerasNow() = viewModelScope.launch {
        protectAction = "Contacting Dream Machine Pro at ${config.udmHost}…"
        refreshProtect()
        protectAction = if (protectCams.isNotEmpty() && !protectStatus.contains("rejected") && !protectStatus.contains("reachable"))
            "✓ Saved · $protectStatus" else protectStatus
        toast(protectStatus)
    }

    // ---------- Hue ----------
    suspend fun refreshHue() {
        val c = config
        if (c.hueKey.isBlank()) { hueStatus = "Not paired"; return }
        val g = withContext(Dispatchers.IO) { Hue.groups(c.hueHost, c.hueKey) }
        if (g == null) hueStatus = "Bridge unreachable or key invalid" else {
            if (hueGroups.isEmpty() || hueGroups.size != g.size) android.util.Log.i("HomeCommandHue", "Loaded " + g.size + " rooms, " + g.sumOf { it.lights.size } + " room lights, " + g.sumOf { it.scenes.size } + " saved scenes")
            hueGroups = g; hueStatus = g.size.toString() + " rooms"
        }
    }

    fun pairHue() = viewModelScope.launch {
        val host = config.hueHost
        for (i in 30 downTo 1) {
            pairing = "Press the round link button on the Hue Bridge… ($i s)"
            val r = withContext(Dispatchers.IO) { Hue.pair(host) }
            if (r.isSuccess) {
                update(config.copy(hueKey = r.getOrThrow()))
                pairing = null; toast("Hue Bridge paired ✓"); return@launch
            }
            val err = r.exceptionOrNull()?.message ?: ""
            if (err.contains("not reachable")) { pairing = null; toast(err); return@launch }
            delay(1000)
        }
        pairing = null; toast("Hue pairing timed out — press the link button, then try again")
    }

    fun hueGroup(id: String, on: Boolean? = null, bri: Int? = null) = viewModelScope.launch {
        val b = JSONObject()
        if (on != null) b.put("on", on)
        if (bri != null) { b.put("on", true); b.put("bri", bri.coerceIn(1, 254)) }
        if (!withContext(Dispatchers.IO) { Hue.action(config.hueHost, config.hueKey, id, b) }) toast("Hue command failed")
        refreshHue()
    }

    fun hueScene(name: String) = viewModelScope.launch {
        val h = config.hueHost; val k = config.hueKey
        if (k.isBlank()) { toast("Pair the Hue Bridge in Settings first"); return@launch }
        when (name) {
            "All On" -> withContext(Dispatchers.IO) { Hue.action(h, k, "0", JSONObject().put("on", true).put("bri", 254).put("ct", 366)) }
            "All Off" -> withContext(Dispatchers.IO) { Hue.action(h, k, "0", JSONObject().put("on", false)) }
            "Night" -> withContext(Dispatchers.IO) { Hue.action(h, k, "0", JSONObject().put("on", true).put("bri", 20).put("ct", 500)) }
            "Movie Mode" -> {
                val keys = parseList(config.movieRooms).map { it.lowercase() }
                val movie = hueGroups.filter { g -> keys.any { g.name.lowercase().contains(it) } }
                withContext(Dispatchers.IO) { Hue.action(h, k, "0", JSONObject().put("on", false)) }
                movie.forEach { withContext(Dispatchers.IO) { Hue.action(h, k, it.id, JSONObject().put("on", true).put("bri", 38).put("ct", 454)) } }
                if (movie.isEmpty()) toast("Movie Mode: no rooms matched '${config.movieRooms}' — edit in Settings")
            }
        }
        delay(400); refreshHue()
    }

    // ---------- Hue control sheet (v1.7) ----------
    /** lightId == null targets the whole room. */
    private fun hueTargets(groupId: String, lightId: String?): List<HueLight> {
        val g = hueGroups.firstOrNull { it.id == groupId } ?: return emptyList()
        return if (lightId == null) g.lights else g.lights.filter { it.id == lightId }
    }

    fun huePower(groupId: String, lightId: String?, on: Boolean) = viewModelScope.launch {
        if (!Hue.setPower(config.hueHost, config.hueKey, groupId, lightId, on)) toast("Hue command failed")
        refreshHue()
    }

    fun hueBrightness(groupId: String, lightId: String?, bri: Int) = viewModelScope.launch {
        if (!Hue.setBrightness(config.hueHost, config.hueKey, groupId, lightId, bri)) toast("Hue command failed")
        delay(300); refreshHue()
    }

    /** Live color updates from the wheel/swatches. No refresh here; the 8 s poll catches up. */
    fun hueColor(groupId: String, lightId: String?, hue: Int, sat: Int) = viewModelScope.launch {
        if (!Hue.setColor(config.hueHost, config.hueKey, groupId, lightId, hue, sat)) toast("Hue color command failed")
    }

    fun hueCt(groupId: String, lightId: String?, ct: Int) = viewModelScope.launch {
        if (!Hue.setCt(config.hueHost, config.hueKey, groupId, lightId, ct)) toast("Hue white temperature failed")
        delay(300); refreshHue()
    }

    fun hueRecallScene(groupId: String, scene: HueScene) = viewModelScope.launch {
        if (!Hue.recallScene(config.hueHost, config.hueKey, groupId, scene.id)) toast("Couldn't start scene " + scene.name)
        delay(500); refreshHue()
    }

    fun hueEffect(groupId: String, lightId: String?, effect: String) = viewModelScope.launch {
        val targets = hueTargets(groupId, lightId)
        if (!Hue.setEffect(config.hueHost, config.hueKey, groupId, lightId, effect, targets)) toast("Hue effect failed")
        delay(500); refreshHue()
    }

    // ---------- Lutron Caséta ----------
    /** User tapped a Lutron switch/slider. */
    fun lutronLevel(zone: LutronZone, level: Int) {
        viewModelScope.launch {
            val ok = lutronCommandMutex.withLock {
                withContext(Dispatchers.IO) { lutron.setLevel(zone.id, level) }
            }
            if (!ok) toast("Lutron command failed at ${config.lutronHost}")
        }
    }

    fun lutronScene(scene: LutronScene) {
        viewModelScope.launch {
            val ok = lutronCommandMutex.withLock {
                withContext(Dispatchers.IO) { lutron.pressScene(scene.id) }
            }
            if (ok) toast("Lutron scene: ${scene.name}") else toast("Lutron command failed at ${config.lutronHost}")
        }
    }

    private fun reconnectLutron() = viewModelScope.launch {
        withContext(Dispatchers.IO) { lutron.reconnect() }
    }

    fun onForeground() { if (!lutronConnected) reconnectLutron() }

    override fun onCleared() {
        val previous = lutronLifecycleJob
        CoroutineScope(Dispatchers.IO).launch {
            previous?.join()
            withContext(Dispatchers.IO) { lutron.stop() }
        }
        super.onCleared()
    }

    // ---------- Denon ----------
    suspend fun refreshDenon() { denon = withContext(Dispatchers.IO) { Denon.status(config.denonHost) } }

    fun denonCmd(vararg cmds: String) = viewModelScope.launch {
        if (!withContext(Dispatchers.IO) { Denon.send(config.denonHost, *cmds) }) toast("Denon not reachable at ${config.denonHost}")
        delay(500); refreshDenon()
    }

    fun denonVolume(abs: Double) = denonCmd(Denon.volumeCommand(abs))

    // ---------- Harmony ----------
    suspend fun refreshHarmony() { harmonyActivity = withContext(Dispatchers.IO) { Harmony.currentActivity(config.harmonyHost) } }

    fun harmonyStart(label: String, id: String) = viewModelScope.launch {
        // LG C9: activities that turn the system on also wake the TV over Wi-Fi; Power Off also turns the TV off over IP.
        val lgAction: String? = when {
            id.trim() == "-1" || label.contains("power off", true) -> "off"
            id.trim() in LG_WAKE_ACTIVITIES -> "wake"
            else -> null
        }
        toast(when (lgAction) {
            "wake" -> "Harmony: starting $label… waking LG C9"
            "off" -> "Harmony: powering off… turning LG C9 off"
            else -> "Harmony: starting $label…"
        })
        coroutineScope {
            val harmony = async(Dispatchers.IO) { Harmony.startActivity(config.harmonyHost, id) }
            val lg = async(Dispatchers.IO) {
                when (lgAction) { "wake" -> lgTv.wakeTv(); "off" -> lgTv.turnOff(); else -> null }
            }
            val hOk = harmony.await()
            val lOk = lg.await()
            if (!hOk) toast("Harmony hub not reachable at ${config.harmonyHost}")
            if (lOk == false) toast(if (lgAction == "off") "LG C9 didn't accept the power-off command" else "LG C9 wake packets couldn't be sent")
            else if (lOk == true) android.util.Log.i("HomeCommandLG", "LG C9 $lgAction sent alongside Harmony '$label'")
        }
        delay(3000); refreshHarmony(); refreshLg()
    }

    // ---------- LG C9 ----------
    suspend fun refreshLg() { lgOnline = lgTv.isOnline() }

    fun lgWake() = viewModelScope.launch {
        toast("LG C9: sending wake over Wi-Fi…")
        val ok = withContext(Dispatchers.IO) { lgTv.wakeTv() }
        if (!ok) toast("LG C9 wake packets couldn't be sent")
        // The TV takes a few seconds to boot before webOS answers on :3000.
        repeat(4) { delay(3000); refreshLg(); if (lgOnline == true) return@launch }
    }

    fun lgOff() = viewModelScope.launch {
        toast("LG C9: turning off…")
        val ok = withContext(Dispatchers.IO) { lgTv.turnOff() }
        if (!ok) toast("LG C9 didn't accept the power-off command (TV off or unreachable?)")
        delay(2500); refreshLg()
    }

    // ---------- LAN health ----------
    fun testLan() = viewModelScope.launch {
        val c = config
        val targets = listOf(
            Triple("UniFi Dream Machine Pro", c.udmHost, 443),
            Triple("Philips Hue Bridge", c.hueHost, 80),
            Triple("Lutron Caséta Hub (LEAP)", c.lutronHost, 8081),
            Triple("Denon AVR (telnet)", c.denonHost, 23),
            Triple("Denon AVR (http)", c.denonHost, 8080),
            Triple("Harmony Hub", c.harmonyHost, 8088),
            Triple("LG C9 TV (webOS)", LgWebOsClient.DEFAULT_HOST, LgWebOsClient.PORT),
            Triple("Internet (Open-Meteo)", "api.open-meteo.com", 443),
        )
        lanChecks = targets.map { LanCheck(it.first, "${it.second}:${it.third}", null) }
        val res = targets.map { t -> async { LanCheck(t.first, "${t.second}:${t.third}", Net.tcp(t.second, t.third)) } }.awaitAll()
        lanChecks = res
        refreshProtect(); refreshHue(); refreshDenon()
        if (!lutronConnected) reconnectLutron()
        toast("Home LAN: ${res.count { it.ok == true }}/${res.size} reachable")
    }
}

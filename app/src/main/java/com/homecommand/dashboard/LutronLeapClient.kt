package com.homecommand.dashboard

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory

/** One Lutron Caséta load (dimmer or switch). [name] is the friendly "Area + device" name, e.g. "Den Light". */
data class LutronZone(
    val id: String,
    val name: String,
    val area: String,
    val deviceType: String,
    val dimmer: Boolean,
    val level: Int,
) {
    val isOn: Boolean get() = level > 0
}

data class LutronScene(val id: String, val name: String)

/**
 * Native Lutron Caséta LEAP client (mutual-TLS on port 8081).
 *
 * The client certificate/key belong in res/raw/lutron_client.p12 and the bridge CA in res/raw/lutron_ca.crt.
 * Both are device-specific credentials: they are gitignored and NOT included in this repository.
 * Without them the client stays disconnected and reports that the certificates are missing.
 *
 * A single background coroutine owns the socket: it connects,
 * reads areas/devices/zones/statuses/virtual buttons (read-only), subscribes to /zone/status so physical wall
 * switches update the tablet live, pings every 45 s, and reconnects with backoff. Commands are written on the
 * same socket. Nothing is ever logged that contains key or certificate material.
 */
class LutronLeapClient(private val appContext: Context) {
    companion object {
        const val TAG = "HomeCommandLutron"
        const val PORT = 8081
        private val P12_PASSWORD: String = BuildConfig.LUTRON_P12_PASSWORD
        private const val PING_MS = 45_000L
        private const val STALE_MS = 120_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    @Volatile private var host: String = BuildConfig.DEFAULT_LUTRON_HOST
    @Volatile private var socket: SSLSocket? = null
    @Volatile private var generation = 0

    private val _zones = MutableStateFlow<List<LutronZone>>(emptyList())
    val zones: StateFlow<List<LutronZone>> = _zones
    private val _scenes = MutableStateFlow<List<LutronScene>>(emptyList())
    val scenes: StateFlow<List<LutronScene>> = _scenes
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected
    private val _status = MutableStateFlow("Connecting…")
    val status: StateFlow<String> = _status

    private val lifecycleActions = kotlinx.coroutines.channels.Channel<() -> Unit>(kotlinx.coroutines.channels.Channel.UNLIMITED)

    init {
        scope.launch(Dispatchers.IO) {
            withContext(Dispatchers.IO) {
                for (action in lifecycleActions) {
                    try {
                        action()
                    } catch (e: Exception) {
                        Log.w(TAG, "LEAP lifecycle action failed: " + e.javaClass.simpleName)
                    }
                }
            }
        }
    }

    private val stateLock = Any()
    private val closeLock = Any()
    private val writeLock = Any()
    private var sslContext: SSLContext? = null

    // Inventory caches (LEAP ids without the "/zone/" prefix)
    private val zoneInfo = LinkedHashMap<String, Triple<String, String, Boolean>>() // id -> (name, deviceType, dimmer)
    private val zoneArea = HashMap<String, String>()
    private val levels = HashMap<String, Int>()
    private var rawAreas: JSONArray? = null
    private var rawDevices: JSONArray? = null
    private var rawZones: JSONArray? = null

    private fun rebuildZones() {
        val zones = rawZones ?: return
        val areas = HashMap<String, String>()
        rawAreas?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i)
                idOf(a.optString("href"))?.let { areas[it] = a.optString("Name") }
            }
        }
        val devArea = HashMap<String, String>()
        val devType = HashMap<String, String>()
        val devName = HashMap<String, String>()
        rawDevices?.let { arr ->
            for (i in 0 until arr.length()) {
                val d = arr.getJSONObject(i)
                val id = idOf(d.optString("href")) ?: continue
                devName[id] = d.optString("Name")
                devType[id] = d.optString("DeviceType")
                idOf(d.optJSONObject("AssociatedArea")?.optString("href"))?.let { devArea[id] = areas[it] ?: "" }
            }
        }
        zoneInfo.clear()
        zoneArea.clear()
        for (i in 0 until zones.length()) {
            val z = zones.getJSONObject(i)
            val id = idOf(z.optString("href")) ?: continue
            val devId = idOf(z.optJSONObject("Device")?.optString("href"))
            val dt = devId?.let { devType[it] } ?: ""
            val name = (devId?.let { devName[it] } ?: z.optString("Name")).ifBlank { z.optString("Name") }
            val area = devId?.let { devArea[it] } ?: ""
            val dimmer = z.optString("ControlType").equals("Dimmed", true) || dt.contains("Dimmer", true)
            zoneInfo[id] = Triple(friendly(area, name), dt.ifBlank { if (dimmer) "WallDimmer" else "WallSwitch" }, dimmer)
            zoneArea[id] = area
        }
        publishZones()
    }

    fun start(newHost: String) {
        lifecycleActions.trySend {
            if (loop?.isActive == true && newHost == host) return@trySend
            host = newHost
            generation += 1
            loop?.cancel()
            closeSocketBlocking()
            val gen = generation
            loop = scope.launch(Dispatchers.IO) { withContext(Dispatchers.IO) { runLoop(gen) } }
        }
    }

    fun stop() {
        lifecycleActions.trySend {
            generation += 1
            loop?.cancel(); loop = null
            closeSocketBlocking()
        }
    }

    /** Drop the socket only if the session is not currently healthy, so a foreground resume never kills a live link. */
    suspend fun reconnect() = withContext(Dispatchers.IO) {
        if (_connected.value) return@withContext
        Log.i(TAG, "LEAP reconnect requested")
        closeSocketBlocking()
    }

    private fun closeSocketBlocking(expected: SSLSocket? = null) {
        val s = synchronized(closeLock) {
            val current = socket
            if (expected != null && current !== expected) return
            socket = null
            current
        }
        if (s != null) runCatching { s.close() }
    }

    private suspend fun closeSocket(expected: SSLSocket? = null) =
        withContext(NonCancellable + Dispatchers.IO) { closeSocketBlocking(expected) }

    private fun rawId(name: String): Int = appContext.resources.getIdentifier(name, "raw", appContext.packageName)

    /** True when both locally supplied LEAP credential files are present in res/raw. */
    private fun hasCredentials(): Boolean = rawId("lutron_client") != 0 && rawId("lutron_ca") != 0

    private fun buildSslContext(): SSLContext {
        sslContext?.let { return it }
        val client = KeyStore.getInstance("PKCS12")
        appContext.resources.openRawResource(rawId("lutron_client")).use { client.load(it, P12_PASSWORD.toCharArray()) }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(client, P12_PASSWORD.toCharArray())

        val ca: X509Certificate = appContext.resources.openRawResource(rawId("lutron_ca")).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
        val trust = KeyStore.getInstance(KeyStore.getDefaultType())
        trust.load(null, null)
        trust.setCertificateEntry("lutron-ca", ca)
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(trust)

        val ctx = SSLContext.getInstance("TLS")
        ctx.init(kmf.keyManagers, tmf.trustManagers, null)
        sslContext = ctx
        return ctx
    }

    private suspend fun runLoop(gen: Int) {
        var backoff = 2_000L
        while (scope.isActive && gen == generation) {
            val target = host
            if (!hasCredentials()) {
                _connected.value = false
                _status.value = "Lutron LEAP certificates not installed (see README)"
                delay(60_000L)
                continue
            }
            try {
                _status.value = "Connecting to $target:$PORT…"
                val raw = Socket()
                raw.connect(InetSocketAddress(target, PORT), 6_000)
                raw.keepAlive = true
                raw.tcpNoDelay = true
                val s = buildSslContext().socketFactory.createSocket(raw, target, PORT, true) as SSLSocket
                s.enabledProtocols = s.enabledProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
                // The bridge certificate CN is its serial/MAC, not the IP, so hostname verification stays off;
                // the chain is still verified against the Lutron bridge CA and we present our client certificate.
                s.soTimeout = 15_000
                s.startHandshake()
                synchronized(closeLock) { socket = s }
                Log.i(TAG, "LEAP TLS connected to $target:$PORT (" + s.session.protocol + ", " + s.session.cipherSuite + ")")
                backoff = 2_000L
                session(s, target, gen)
            } catch (e: Exception) {
                if (gen != generation) return
                _connected.value = false
                _status.value = "Lutron hub unreachable at $target:$PORT (" + (e.javaClass.simpleName) + ")"
                Log.w(TAG, "LEAP connection to $target:$PORT failed: " + e.javaClass.simpleName + ": " + (e.message ?: "") + " @ " + (e.stackTrace.firstOrNull()?.toString() ?: ""))
            } finally {
                closeSocket()
                _connected.value = false
            }
            if (gen != generation) return
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(30_000L)
        }
    }

    private suspend fun session(s: SSLSocket, target: String, gen: Int) {
        // Initial inventory — all read-only.
        send(s, read("/area", "hc-area"))
        send(s, read("/device", "hc-device"))
        send(s, read("/zone", "hc-zone"))
        send(s, read("/zone/status", "hc-zstatus"))
        send(s, read("/virtualbutton", "hc-vb"))
        send(s, JSONObject().put("CommuniqueType", "SubscribeRequest").put("Header", JSONObject().put("Url", "/zone/status").put("ClientTag", "hc-sub")))

        // Byte-wise line reader: BufferedReader can lose buffered bytes when a socket read times out.
        val input = s.inputStream
        val lineBuf = java.io.ByteArrayOutputStream()
        var lastRx = System.currentTimeMillis()
        var lastPing = System.currentTimeMillis()
        var lastPoll = System.currentTimeMillis()

        while (scope.isActive && gen == generation && !s.isClosed) {
            var line: String? = null
            try {
                while (true) {
                    val b = input.read()
                    if (b < 0) throw java.io.EOFException("LEAP socket closed by hub")
                    if (b == '\n'.code) { line = lineBuf.toString("UTF-8"); lineBuf.reset(); break }
                    if (b != '\r'.code) lineBuf.write(b)
                }
            } catch (e: java.net.SocketTimeoutException) {
                line = null
            }
            val now = System.currentTimeMillis()
            if (line != null) {
                lastRx = now
                if (line.isNotBlank()) {
                    runCatching { handle(JSONObject(line)) }
                        .onFailure { Log.w(TAG, "LEAP parse error: " + it.javaClass.simpleName) }
                }
            }
            if (now - lastPing >= PING_MS) {
                sendPeriodic(s, read("/server/1/status/ping", "hc-ping"))
                lastPing = now
            }
            // Safety net in case a subscription update is missed.
            if (now - lastPoll >= 30_000L) {
                sendPeriodic(s, read("/zone/status", "hc-zstatus"))
                lastPoll = now
            }
            if (now - lastRx >= STALE_MS) throw java.io.IOException("no LEAP traffic for " + (STALE_MS / 1000) + "s")
        }
    }

    private fun read(url: String, tag: String) =
        JSONObject().put("CommuniqueType", "ReadRequest").put("Header", JSONObject().put("Url", url).put("ClientTag", tag))

    private suspend fun send(s: SSLSocket, msg: JSONObject) = withContext(Dispatchers.IO) {
        synchronized(writeLock) {
            val out = s.outputStream
            out.write((msg.toString() + "\r\n").toByteArray(Charsets.UTF_8))
            out.flush()
        }
    }

    /** Periodic read requests: keep the connection unless the write fails with an actual I/O error. */
    private suspend fun sendPeriodic(s: SSLSocket, msg: JSONObject) = withContext(Dispatchers.IO) {
        try {
            send(s, msg)
        } catch (e: java.io.IOException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "LEAP periodic request failed: " + e.javaClass.simpleName)
        }
    }

    private fun idOf(href: String?): String? = href?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }

    private fun handle(j: JSONObject) {
        synchronized(stateLock) { handleLocked(j) }
    }

    private fun handleLocked(j: JSONObject) {
        val type = j.optString("CommuniqueType")
        val header = j.optJSONObject("Header") ?: JSONObject()
        val url = header.optString("Url")
        val tag = header.optString("ClientTag")
        val body = j.optJSONObject("Body") ?: JSONObject()

        if (type == "ReadResponse" || type == "UpdateResponse") {
            // Responses can arrive in any order, so cache the raw inventory and rebuild names whenever a piece arrives.
            var inventoryChanged = false
            body.optJSONArray("Areas")?.let { rawAreas = it; inventoryChanged = true }
            body.optJSONArray("Devices")?.let { rawDevices = it; inventoryChanged = true }
            body.optJSONArray("Zones")?.let { rawZones = it; inventoryChanged = true }
            if (inventoryChanged) rebuildZones()
            body.optJSONArray("ZoneStatuses")?.let { applyStatuses(it) }
            body.optJSONObject("ZoneStatus")?.let { applyStatuses(JSONArray().put(it)) }
            body.optJSONArray("VirtualButtons")?.let { arr ->
                val scenes = ArrayList<LutronScene>()
                for (i in 0 until arr.length()) {
                    val b = arr.getJSONObject(i)
                    val name = b.optString("Name")
                    val id = idOf(b.optString("href")) ?: continue
                    // Only named scenes (the bridge also lists dozens of unused "Button N" placeholders).
                    if (name.isNotBlank() && !name.matches(Regex("Button \\d+"))) scenes.add(LutronScene(id, name))
                }
                _scenes.value = scenes
                if (tag == "hc-vb") {
                    Log.i(TAG, "LEAP scenes loaded: " + scenes.joinToString { it.name + " (virtualbutton " + it.id + ")" })
                }
            }
        }
        if (type == "ExceptionResponse") {
            Log.w(TAG, "LEAP exception for $url: " + header.optString("StatusCode"))
        }
    }

    private fun friendly(area: String, dev: String): String {
        if (area.isBlank() || area.equals("root", true)) return dev
        if (dev.startsWith(area, true)) return dev
        // "Den" + "Light" -> "Den Light"; "Exterior" + "Deck" -> "Exterior Deck"
        return "$area $dev"
    }

    private fun applyStatuses(arr: JSONArray) {
        for (i in 0 until arr.length()) {
            val st = arr.getJSONObject(i)
            val zid = idOf(st.optJSONObject("Zone")?.optString("href")) ?: Regex("/zone/(\\d+)").find(st.optString("href"))?.groupValues?.get(1) ?: continue
            if (st.has("Level")) levels[zid] = st.optDouble("Level", 0.0).toInt().coerceIn(0, 100)
        }
        publishZones()
    }

    private var announced = false
    private fun publishZones() {
        if (zoneInfo.isEmpty()) return
        val list = zoneInfo.map { (id, info) ->
            LutronZone(id, info.first, zoneArea[id] ?: "", info.second, info.third, levels[id] ?: 0)
        }.sortedBy { it.id.toIntOrNull() ?: 999 }
        _zones.value = list
        _connected.value = true
        val on = list.count { it.isOn }
        _status.value = "Connected · " + list.size + " switches & dimmers · " + on + " on"
        if (!announced && levels.isNotEmpty()) {
            announced = true
            list.forEach { Log.i(TAG, "  zone " + it.id + " · " + it.name + " · " + it.deviceType + " · level " + it.level) }
        }
    }

    private suspend fun writeCommand(msg: JSONObject, what: String): Boolean = withContext(Dispatchers.IO) {
        val s = socket ?: return@withContext false
        return@withContext try {
            send(s, msg); Log.i(TAG, "LEAP command sent: $what"); true
        } catch (e: java.io.IOException) {
            Log.w(TAG, "LEAP command failed: $what (" + e.javaClass.simpleName + ")")
            closeSocket(s)
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Non-I/O failures (such as NetworkOnMainThreadException) must not drop a healthy connection.
            Log.w(TAG, "LEAP command failed: $what (" + e.javaClass.simpleName + ")")
            false
        }
    }

    /** Set a zone level 0..100 (switches: 0 = off, 100 = on). Only called from a user tap in the UI. */
    suspend fun setLevel(zoneId: String, level: Int): Boolean = withContext(Dispatchers.IO) {
        val l = level.coerceIn(0, 100)
        val msg = JSONObject()
            .put("CommuniqueType", "CreateRequest")
            .put("Header", JSONObject().put("Url", "/zone/$zoneId/commandprocessor").put("ClientTag", "hc-cmd"))
            .put(
                "Body",
                JSONObject().put(
                    "Command",
                    JSONObject().put("CommandType", "GoToLevel")
                        .put("Parameter", JSONArray().put(JSONObject().put("Type", "Level").put("Value", l))),
                ),
            )
        // Optimistic local update; the LEAP status subscription confirms it.
        synchronized(stateLock) {
            levels[zoneId] = l
            publishZones()
        }
        return@withContext writeCommand(msg, "zone $zoneId -> $l")
    }

    /** Trigger a scene (virtual button), e.g. Emergency. Only called from a confirmed user tap. */
    suspend fun pressScene(buttonId: String): Boolean = withContext(Dispatchers.IO) {
        val msg = JSONObject()
            .put("CommuniqueType", "CreateRequest")
            .put("Header", JSONObject().put("Url", "/virtualbutton/$buttonId/commandprocessor").put("ClientTag", "hc-scene"))
            .put("Body", JSONObject().put("Command", JSONObject().put("CommandType", "PressAndRelease")))
        return@withContext writeCommand(msg, "virtualbutton $buttonId PressAndRelease")
    }
}

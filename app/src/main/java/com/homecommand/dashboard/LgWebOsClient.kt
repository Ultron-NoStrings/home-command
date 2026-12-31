package com.homecommand.dashboard

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * LG OLED65C9PUA (webOS) control over the home LAN.
 *  - Power on: Wake-on-LAN magic packets (Wi-Fi + wired MAC). Needs "Mobile TV On → Turn On via Wi-Fi" on the TV.
 *  - Power off / input / mute: SSAP over ws://host:3000, registered with the paired client key.
 * Every call runs on Dispatchers.IO. The client key is never logged.
 */
class LgWebOsClient(
    private val host: String = DEFAULT_HOST,
    private val clientKey: String = BuildConfig.DEFAULT_LG_KEY.trim(),
) {
    companion object {
        val DEFAULT_HOST: String = BuildConfig.DEFAULT_LG_HOST
        const val PORT = 3000
        // Wi-Fi and wired MACs for Wake-on-LAN, from local.properties (placeholders by default).
        val MACS = listOf(BuildConfig.LG_MAC_WIFI, BuildConfig.LG_MAC_WIRED).filter { it.isNotBlank() }
        private const val TAG = "HomeCommandLG"
    }

    val hasKey: Boolean get() = clientKey.isNotBlank()

    /** Lightweight reachability check: webOS accepts connections on :3000 while the TV is on. */
    suspend fun isOnline(): Boolean = withContext(Dispatchers.IO) {
        runCatching { Socket().use { it.connect(InetSocketAddress(host, PORT), 1200); true } }.getOrDefault(false)
    }

    private fun magicPacket(mac: String): ByteArray {
        val m = mac.split(':', '-').map { it.toInt(16).toByte() }.toByteArray()
        require(m.size == 6) { "bad MAC" }
        val p = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) p[i] = 0xFF.toByte()
        for (i in 0 until 16) System.arraycopy(m, 0, p, 6 + i * 6, 6)
        return p
    }

    /** Sends WoL magic packets for both MACs to global broadcast, subnet broadcast and the TV IP, 3 rounds 250 ms apart. */
    suspend fun wakeTv(): Boolean = withContext(Dispatchers.IO) {
        val packets = MACS.map { magicPacket(it) }
        val targets = listOf("255.255.255.255", "192.168.1.255", host).mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
        var sent = 0
        val sock = runCatching { DatagramSocket().apply { broadcast = true } }.getOrNull() ?: return@withContext false
        sock.use { s ->
            repeat(3) { round ->
                for (p in packets) for (t in targets) {
                    if (runCatching { s.send(DatagramPacket(p, p.size, t, 9)) }.isSuccess) sent++
                }
                if (round < 2) delay(250)
            }
        }
        android.util.Log.i(TAG, "Wake-on-LAN: sent $sent magic packets")
        sent > 0
    }

    suspend fun turnOff(): Boolean = ssap("off", "ssap://system/turnOff", null)

    suspend fun switchInput(inputId: String): Boolean =
        ssap("input", "ssap://tv/switchInput", JSONObject().put("inputId", inputId))

    suspend fun setMute(muted: Boolean): Boolean =
        ssap("mute", "ssap://audio/setMute", JSONObject().put("mute", muted))

    /** Optional: webOS power state string (e.g. "Active", "Screen Off"), or null if unreachable. */
    suspend fun powerState(): String? {
        var state: String? = null
        ssap("power", "ssap://com.webos.service.tvpower/power/getPowerState", null) { p -> state = p?.optString("state")?.ifBlank { null } }
        return state
    }

    /**
     * Opens a short-lived WebSocket, registers with the client key, sends one request, waits for its reply, closes.
     * Returns true when the TV answered the request without an error.
     */
    private suspend fun ssap(
        id: String,
        uri: String,
        payload: JSONObject?,
        onPayload: ((JSONObject?) -> Unit)? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        if (clientKey.isBlank()) { android.util.Log.w(TAG, "No LG client key baked in"); return@withContext false }
        val registered = CompletableDeferred<Boolean>()
        val answered = CompletableDeferred<Boolean>()
        val client = Net.lan.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(0, TimeUnit.SECONDS).build()
        val req = Request.Builder().url("ws://$host:$PORT").build()
        var ws: WebSocket? = null
        try {
            ws = client.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val reg = JSONObject().put("type", "register").put("id", "reg")
                        .put("payload", JSONObject().put("client-key", clientKey))
                    webSocket.send(reg.toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val o = runCatching { JSONObject(text) }.getOrNull() ?: return
                    val type = o.optString("type")
                    when {
                        type == "registered" -> {
                            registered.complete(true)
                            val m = JSONObject().put("type", "request").put("id", id).put("uri", uri)
                            if (payload != null) m.put("payload", payload)
                            webSocket.send(m.toString())
                        }
                        type == "error" && o.optString("id") == "reg" -> {
                            android.util.Log.w(TAG, "LG registration rejected")
                            registered.complete(false); answered.complete(false)
                        }
                        o.optString("id") == id -> {
                            val ok = type != "error" && (o.optJSONObject("payload")?.optBoolean("returnValue", true) ?: true)
                            if (!ok) android.util.Log.w(TAG, "LG request $uri failed")
                            onPayload?.invoke(o.optJSONObject("payload"))
                            answered.complete(ok)
                        }
                        // "response" with pairingType while a prompt is pending: keep waiting for "registered".
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { registered.complete(false); answered.complete(false) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    android.util.Log.w(TAG, "LG socket failure: " + t.javaClass.simpleName)
                    registered.complete(false); answered.complete(false)
                }
            })
            if (withTimeoutOrNull(5000) { registered.await() } != true) return@withContext false
            withTimeoutOrNull(4000) { answered.await() } ?: run {
                // The TV may drop the socket while powering off before replying; registration succeeded and the command was sent.
                id == "off"
            }
        } finally {
            ws?.close(1000, null)
        }
    }
}

package com.homecommand.dashboard

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

private val JSON = "application/json".toMediaType()

object Net {
    /** LAN client. The Dream Machine and Hue bridge use self-signed certs, so TLS checks are relaxed for these LAN calls only. */
    val lan: OkHttpClient by lazy {
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(tm), SecureRandom())
        OkHttpClient.Builder()
            .sslSocketFactory(ctx.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
    val web: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()
    }

    suspend fun get(url: String, headers: Map<String, String> = emptyMap(), client: OkHttpClient = lan): String? = withContext(Dispatchers.IO) {
        runCatching {
            val b = Request.Builder().url(url)
            headers.forEach { (k, v) -> b.header(k, v) }
            client.newCall(b.build()).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull()
    }

    suspend fun getStatus(url: String, headers: Map<String, String> = emptyMap()): Pair<Int, String?> = withContext(Dispatchers.IO) {
        runCatching {
            val b = Request.Builder().url(url)
            headers.forEach { (k, v) -> b.header(k, v) }
            lan.newCall(b.build()).execute().use { r -> r.code to r.body?.string() }
        }.getOrElse { -1 to it.message }
    }

    suspend fun getBytes(url: String, headers: Map<String, String> = emptyMap()): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val b = Request.Builder().url(url)
            headers.forEach { (k, v) -> b.header(k, v) }
            lan.newCall(b.build()).execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null }
        }.getOrNull()
    }

    suspend fun send(method: String, url: String, body: String, headers: Map<String, String> = emptyMap()): String? = withContext(Dispatchers.IO) {
        runCatching {
            val b = Request.Builder().url(url).method(method, body.toRequestBody(JSON))
            headers.forEach { (k, v) -> b.header(k, v) }
            lan.newCall(b.build()).execute().use { r -> if (r.isSuccessful) (r.body?.string() ?: "") else null }
        }.getOrNull()
    }

    suspend fun tcp(host: String, port: Int, timeoutMs: Int = 1800): Boolean = withContext(Dispatchers.IO) {
        runCatching { Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs); true } }.getOrDefault(false)
    }
}

// ---------------- UniFi Protect (local Integration API v1) ----------------
data class ProtectCam(val id: String, val name: String, val state: String, val model: String) {
    val online: Boolean get() = state.equals("CONNECTED", true)
}

object Protect {
    private fun base(host: String) = "https://$host/proxy/protect/integration/v1"
    private fun h(key: String) = mapOf("X-API-KEY" to key, "Accept" to "application/json")

    /** Returns cameras or throws with a readable reason. */
    suspend fun cameras(host: String, key: String): List<ProtectCam> {
        val (code, body) = Net.getStatus("${base(host)}/cameras", h(key))
        if (code == 401 || code == 403) error("Protect API key rejected (HTTP $code). Create a local key in Protect → Settings → Control Plane → Integrations.")
        if (code != 200 || body == null) error("Protect not reachable at $host (HTTP $code)")
        val arr = JSONArray(body)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            ProtectCam(o.optString("id"), o.optString("name"), o.optString("state"), o.optString("modelKey"))
        }
    }

    /** Existing RTSPS stream URLs for a camera (quality -> url). Read-only. */
    suspend fun streams(host: String, key: String, id: String): Map<String, String> {
        val body = Net.get("${base(host)}/cameras/$id/rtsps-stream", h(key)) ?: return emptyMap()
        return runCatching {
            val o = JSONObject(body)
            listOf("high", "medium", "low", "package").mapNotNull { q ->
                val v = o.optString(q, "")
                if (v.isNotBlank() && v != "null") q to v else null
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    /** One-time, user-initiated: ask Protect to create RTSPS streams for a camera. */
    suspend fun enableStreams(host: String, key: String, id: String): Boolean =
        Net.send("POST", "${base(host)}/cameras/$id/rtsps-stream", """{"qualities":["high","low"]}""", h(key)) != null

    fun snapshotUrl(host: String, id: String, hq: Boolean) = "${base(host)}/cameras/$id/snapshot?highQuality=$hq"
    fun headers(key: String) = h(key)

    /** ExoPlayer RTSP: convert Protect's SRTP rtsps://host:7441/alias?enableSrtp to plain rtsp://host:7447/alias. */
    fun playable(url: String): String {
        if (!url.startsWith("rtsps://")) return url
        val noQuery = url.substringBefore('?')
        return noQuery.replaceFirst("rtsps://", "rtsp://").replace(":7441/", ":7447/")
    }
}

// ---------------- Philips Hue (local CLIP v1 REST + CLIP v2 for dynamics) ----------------
data class HueLight(
    val id: String,
    val name: String,
    val on: Boolean,
    val bri: Int,
    val supportsColor: Boolean,
    val supportsCt: Boolean,
    val hue: Int?,
    val sat: Int?,
    val ct: Int?,
    val colormode: String?,
    val reachable: Boolean,
    val effect: String?,
    /** CLIP v2 resource id, when the bridge exposes v2 for this light. */
    val v2Id: String? = null,
    /** v2 dynamic effects this light supports, e.g. candle, fire. */
    val v2Effects: List<String> = emptyList(),
    val v2Effect: String? = null,
) {
    val supportsCandle: Boolean get() = v2Id != null && "candle" in v2Effects
    val supportsFire: Boolean get() = v2Id != null && "fire" in v2Effects
}

data class HueScene(val id: String, val name: String, val group: String)

data class HueGroup(
    val id: String,
    val name: String,
    val type: String,
    val anyOn: Boolean,
    val bri: Int,
    val lightIds: List<String> = emptyList(),
    val lights: List<HueLight> = emptyList(),
    val scenes: List<HueScene> = emptyList(),
) {
    val supportsColor: Boolean get() = lights.any { it.supportsColor }
    val supportsCt: Boolean get() = lights.any { it.supportsCt }
}

object Hue {
    suspend fun pair(host: String): Result<String> {
        val body = Net.send("POST", "http://$host/api", """{"devicetype":"home_command#galaxy_tab"}""")
            ?: return Result.failure(Exception("Bridge not reachable at $host"))
        return runCatching {
            val o = JSONArray(body).getJSONObject(0)
            if (o.has("success")) o.getJSONObject("success").getString("username")
            else throw Exception(o.optJSONObject("error")?.optString("description") ?: "Pairing failed")
        }
    }

    private fun ids(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }

    private data class V2Info(val v2Id: String, val effects: List<String>, val status: String?)

    /** Read-only CLIP v2 light list, keyed by v1 light id. Empty if v2 is unavailable. */
    private suspend fun v2Lights(host: String, key: String): Map<String, V2Info> {
        val body = Net.get("https://$host/clip/v2/resource/light", mapOf("hue-application-key" to key)) ?: return emptyMap()
        return runCatching {
            val data = JSONObject(body).optJSONArray("data") ?: return emptyMap()
            val out = HashMap<String, V2Info>()
            for (i in 0 until data.length()) {
                val o = data.getJSONObject(i)
                val v1 = o.optString("id_v1", "")
                if (!v1.startsWith("/lights/")) continue
                val fx = o.optJSONObject("effects")
                out[v1.removePrefix("/lights/")] = V2Info(o.optString("id"), ids(fx?.optJSONArray("effect_values")), fx?.optString("status"))
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun parseLight(id: String, l: JSONObject, v2: V2Info?): HueLight {
        val st = l.optJSONObject("state") ?: JSONObject()
        return HueLight(
            id = id,
            name = l.optString("name", "Light $id"),
            on = st.optBoolean("on"),
            bri = st.optInt("bri", 0),
            supportsColor = st.has("hue") || st.has("xy"),
            supportsCt = st.has("ct"),
            hue = if (st.has("hue")) st.optInt("hue") else null,
            sat = if (st.has("sat")) st.optInt("sat") else null,
            ct = if (st.has("ct")) st.optInt("ct") else null,
            colormode = if (st.has("colormode")) st.optString("colormode") else null,
            reachable = st.optBoolean("reachable", true),
            effect = if (st.has("effect")) st.optString("effect") else null,
            v2Id = v2?.v2Id,
            v2Effects = v2?.effects ?: emptyList(),
            v2Effect = v2?.status,
        )
    }

    /** Rooms/zones with their member lights and saved Bridge scenes. Read-only. */
    suspend fun groups(host: String, key: String): List<HueGroup>? {
        val body = Net.get("http://$host/api/$key/groups") ?: return null
        val lightsBody = Net.get("http://$host/api/$key/lights")
        val scenesBody = Net.get("http://$host/api/$key/scenes")
        val v2 = v2Lights(host, key)
        return runCatching {
            if (body.trimStart().startsWith("[")) return null // error (e.g. unauthorized user)
            val lightsJson = lightsBody?.let { runCatching { JSONObject(it) }.getOrNull() }
            val allLights = HashMap<String, HueLight>()
            lightsJson?.keys()?.forEach { id -> allLights[id] = parseLight(id, lightsJson.getJSONObject(id), v2[id]) }

            val scenesJson = scenesBody?.let { runCatching { JSONObject(it) }.getOrNull() }
            val scenesByGroup = HashMap<String, MutableList<HueScene>>()
            scenesJson?.keys()?.forEach { sid ->
                val s = scenesJson.getJSONObject(sid)
                if (s.optString("type") != "GroupScene") return@forEach
                val g = s.optString("group", "")
                if (g.isBlank()) return@forEach
                scenesByGroup.getOrPut(g) { mutableListOf() }.add(HueScene(sid, s.optString("name", sid), g))
            }

            val o = JSONObject(body)
            o.keys().asSequence().map { id ->
                val g = o.getJSONObject(id)
                val lids = ids(g.optJSONArray("lights"))
                val scenes = (scenesByGroup[id] ?: emptyList())
                    .sortedBy { it.name.lowercase() }
                    .distinctBy { it.name.trim().lowercase() }
                HueGroup(
                    id, g.optString("name"), g.optString("type"),
                    g.optJSONObject("state")?.optBoolean("any_on") ?: false,
                    g.optJSONObject("action")?.optInt("bri", 0) ?: 0,
                    lids,
                    lids.mapNotNull { allLights[it] },
                    scenes,
                )
            }.filter { it.type == "Room" || it.type == "Zone" }.sortedBy { it.name }.toList()
        }.getOrNull()
    }

    /** Hue answers HTTP 200 with an error array on bad requests, so check the body too. */
    private fun ok(body: String?): Boolean = body != null && !body.contains("\"error\"")

    suspend fun action(host: String, key: String, groupId: String, body: JSONObject): Boolean =
        ok(Net.send("PUT", "http://$host/api/$key/groups/$groupId/action", body.toString()))

    suspend fun lightState(host: String, key: String, lightId: String, body: JSONObject): Boolean =
        ok(Net.send("PUT", "http://$host/api/$key/lights/$lightId/state", body.toString()))

    /** Send to a whole room (lightId == null) or one light. */
    private suspend fun put(host: String, key: String, groupId: String, lightId: String?, body: JSONObject): Boolean =
        if (lightId == null) action(host, key, groupId, body) else lightState(host, key, lightId, body)

    suspend fun setPower(host: String, key: String, groupId: String, lightId: String?, on: Boolean) =
        put(host, key, groupId, lightId, JSONObject().put("on", on))

    suspend fun setBrightness(host: String, key: String, groupId: String, lightId: String?, bri: Int) =
        put(host, key, groupId, lightId, JSONObject().put("on", true).put("bri", bri.coerceIn(1, 254)))

    suspend fun setColor(host: String, key: String, groupId: String, lightId: String?, hue: Int, sat: Int, bri: Int? = null): Boolean {
        val b = JSONObject().put("on", true).put("effect", "none").put("hue", hue.coerceIn(0, 65535)).put("sat", sat.coerceIn(0, 254))
        if (bri != null) b.put("bri", bri.coerceIn(1, 254))
        return put(host, key, groupId, lightId, b)
    }

    /** ct in mireds: 153 ≈ 6500K cool daylight … 500 ≈ 2000K warm candlelight. */
    suspend fun setCt(host: String, key: String, groupId: String, lightId: String?, ct: Int) =
        put(host, key, groupId, lightId, JSONObject().put("on", true).put("ct", ct.coerceIn(153, 500)))

    suspend fun recallScene(host: String, key: String, groupId: String, sceneId: String) =
        action(host, key, groupId, JSONObject().put("scene", sceneId))

    private suspend fun v2Effect(host: String, key: String, v2Id: String, effect: String): Boolean =
        ok(Net.send("PUT", "https://$host/clip/v2/resource/light/$v2Id",
            JSONObject().put("effects", JSONObject().put("effect", effect)).toString(),
            mapOf("hue-application-key" to key)))

    /**
     * effect: "none", "colorloop" (v1), "candle" or "fire" (v2 dynamics).
     * [targets] are the lights involved (one light, or every member of the room).
     */
    suspend fun setEffect(host: String, key: String, groupId: String, lightId: String?, effect: String, targets: List<HueLight>): Boolean {
        return when (effect) {
            "candle", "fire" -> {
                val capable = targets.filter { effect in it.v2Effects && it.v2Id != null }
                if (capable.isEmpty()) return false
                // Dynamics only run while the light is on.
                capable.forEach { if (!it.on) lightState(host, key, it.id, JSONObject().put("on", true)) }
                capable.map { v2Effect(host, key, it.v2Id!!, effect) }.all { it }
            }
            "colorloop" -> {
                targets.filter { it.v2Id != null && it.v2Effect != null && it.v2Effect != "no_effect" }
                    .forEach { v2Effect(host, key, it.v2Id!!, "no_effect") }
                put(host, key, groupId, lightId, JSONObject().put("on", true).put("effect", "colorloop"))
            }
            else -> {
                val v1 = put(host, key, groupId, lightId, JSONObject().put("effect", "none"))
                val v2 = targets.filter { it.v2Id != null && it.v2Effect != null && it.v2Effect != "no_effect" }
                    .map { v2Effect(host, key, it.v2Id!!, "no_effect") }.all { it }
                v1 && v2
            }
        }
    }
}

// ---------------- Denon AVR (Telnet :23 control, HTTP :8080 status) ----------------
data class DenonStatus(val power: Boolean, val input: String, val volumeDb: Double?, val mute: Boolean) {
    /** Denon "absolute" scale 0..98 (MV315 = 31.5) = dB + 80. */
    val absolute: Double? get() = volumeDb?.let { it + 80.0 }
}

object Denon {
    suspend fun status(host: String): DenonStatus? {
        val x = Net.get("http://$host:8080/goform/formMainZone_MainZoneXmlStatusLite.xml") ?: return null
        fun v(tag: String) = Regex("<$tag>\\s*<value>([^<]*)</value>").find(x)?.groupValues?.get(1)?.trim()
        return DenonStatus(
            power = v("Power").equals("ON", true),
            input = v("InputFuncSelect") ?: "?",
            volumeDb = v("MasterVolume")?.toDoubleOrNull(),
            mute = v("Mute").equals("on", true),
        )
    }

    suspend fun send(host: String, vararg cmds: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, 23), 2000)
                val out = s.getOutputStream()
                for (c in cmds) { out.write((c + "\r").toByteArray()); out.flush(); Thread.sleep(180) }
                Thread.sleep(120)
            }
            true
        }.getOrDefault(false)
    }

    fun volumeCommand(abs: Double): String {
        val tenths = Math.round(abs.coerceIn(0.0, 98.0) * 2.0) * 5 // nearest 0.5
        val whole = tenths / 10
        return if (tenths % 10 == 0L) "MV%02d".format(whole) else "MV%02d5".format(whole)
    }
}

// ---------------- Logitech Harmony Hub (local WebSocket :8088) ----------------
object Harmony {
    private suspend fun remoteId(host: String): String? {
        val body = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url("http://$host:8088/")
                    .header("Origin", "http://sl.dhg.myharmony.com")
                    .header("Accept", "utf-8")
                    .post("""{"id":1,"cmd":"setup.account?getProvisionInfo","params":{}}""".toRequestBody(JSON))
                    .build()
                Net.lan.newCall(req).execute().use { it.body?.string() }
            }.getOrNull()
        } ?: return null
        return runCatching { JSONObject(body).getJSONObject("data").getString("activeRemoteId") }.getOrNull()
    }

    private suspend fun call(host: String, cmd: String, params: JSONObject, waitMs: Long = 6000): JSONObject? {
        val rid = remoteId(host) ?: return null
        val result = CompletableDeferred<JSONObject?>()
        val msgId = (System.currentTimeMillis() % 100000).toString()
        val req = Request.Builder().url("ws://$host:8088/?domain=svcs.myharmony.com&hubId=$rid").build()
        val ws = Net.lan.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val m = JSONObject().put("hubId", rid).put("timeout", 30)
                    .put("hbus", JSONObject().put("cmd", cmd).put("id", msgId).put("params", params))
                webSocket.send(m.toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val o = runCatching { JSONObject(text) }.getOrNull() ?: return
                if (o.optString("id") == msgId) result.complete(o)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { result.complete(null) }
        })
        val r = withTimeoutOrNull(waitMs) { result.await() }
        ws.close(1000, null)
        return r
    }

    suspend fun startActivity(host: String, activityId: String): Boolean {
        val p = JSONObject().put("async", "true").put("timestamp", 0)
            .put("args", JSONObject().put("rule", "start")).put("activityId", activityId)
        val r = call(host, "harmony.activityengine?runactivity", p)
        return r != null && r.optInt("code", 200) in 100..299
    }

    suspend fun currentActivity(host: String): String? {
        val r = call(host, "vnd.logitech.harmony/vnd.logitech.harmony.engine?getCurrentActivity", JSONObject().put("verb", "get"), 5000)
        return r?.optJSONObject("data")?.optString("result")
    }
}

// ---------------- Weather (Open-Meteo, no key) — location from BuildConfig ----------------
data class Weather(val tempF: Int, val code: Int, val hi: Int, val lo: Int, val wind: Int, val humidity: Int)

object WeatherApi {
    suspend fun local(): Weather? {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=" + BuildConfig.WEATHER_LAT + "&longitude=" + BuildConfig.WEATHER_LON +
            "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m" +
            "&daily=temperature_2m_max,temperature_2m_min&temperature_unit=fahrenheit&wind_speed_unit=mph" +
            "&timezone=America%2FNew_York&forecast_days=1"
        val body = Net.get(url, client = Net.web) ?: return null
        return runCatching {
            val o = JSONObject(body)
            val c = o.getJSONObject("current"); val d = o.getJSONObject("daily")
            Weather(
                Math.round(c.getDouble("temperature_2m")).toInt(), c.getInt("weather_code"),
                Math.round(d.getJSONArray("temperature_2m_max").getDouble(0)).toInt(),
                Math.round(d.getJSONArray("temperature_2m_min").getDouble(0)).toInt(),
                Math.round(c.getDouble("wind_speed_10m")).toInt(), c.getInt("relative_humidity_2m"),
            )
        }.getOrNull()
    }

    fun label(code: Int): String = when (code) {
        0 -> "Clear"; 1 -> "Mostly clear"; 2 -> "Partly cloudy"; 3 -> "Overcast"
        45, 48 -> "Fog"; in 51..57 -> "Drizzle"; in 61..67 -> "Rain"; in 71..77 -> "Snow"
        in 80..82 -> "Showers"; 85, 86 -> "Snow showers"; in 95..99 -> "Thunderstorm"; else -> "—"
    }
}

suspend fun pause(ms: Long) = delay(ms)

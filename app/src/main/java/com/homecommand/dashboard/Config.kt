package com.homecommand.dashboard

import android.content.Context
import org.json.JSONObject

/** Everything is stored locally on the tablet (SharedPreferences). No cloud server. */
data class Config(
    val theme: String = "ice",
    val keepScreenOn: Boolean = true,
    val immersive: Boolean = false,
    // UniFi Protect (home Dream Machine Pro)
    val udmHost: String = BuildConfig.DEFAULT_UDM_HOST,
    val protectApiKey: String = "",
    val preferSnapshots: Boolean = false,
    val rtspOverrides: String = "",
    val primaryCams: String = "Front Door, Nursery, Living Room, Backyard",
    val autoCycleSec: Int = 0,
    // Philips Hue
    val hueHost: String = BuildConfig.DEFAULT_HUE_HOST,
    val hueKey: String = "",
    val movieRooms: String = "Living, TV, Family",
    // Denon AVR-X3500H
    val denonHost: String = BuildConfig.DEFAULT_DENON_HOST,
    val denonInputs: String = "Cable / TV=SAT/CBL\nPS5 / Game=GAME\nMedia Player=MPLAY\nBlu-ray=BD\nAUX2=AUX2",
    // Logitech Harmony Hub
    val harmonyHost: String = BuildConfig.DEFAULT_HARMONY_HOST,
    // Replace the placeholder activity IDs with your own (Harmony app / hub config).
    val harmonyActivities: String = "Watch TV=10000001\nPlay Game Console=10000002\nStreaming Stick=10000003\nPower Off=-1",
    // Linkable tiles (open an app link / web page; nothing is shown as live data)
    val lutronLink: String = "",
    // Lutron Caséta Smart Hub (LEAP, mutual TLS on port 8081; client cert is supplied locally at build time)
    val lutronHost: String = BuildConfig.DEFAULT_LUTRON_HOST,
    val nestLink: String = "",
    val hearthLink: String = "",
    val washerLink: String = "",
    val waterHeaterLink: String = "",
) {
    fun toJson(): String = JSONObject().apply {
        put("theme", theme); put("keepScreenOn", keepScreenOn); put("immersive", immersive)
        put("udmHost", udmHost); put("protectApiKey", protectApiKey); put("preferSnapshots", preferSnapshots)
        put("rtspOverrides", rtspOverrides); put("primaryCams", primaryCams); put("autoCycleSec", autoCycleSec)
        put("hueHost", hueHost); put("hueKey", hueKey); put("movieRooms", movieRooms)
        put("denonHost", denonHost); put("denonInputs", denonInputs)
        put("harmonyHost", harmonyHost); put("harmonyActivities", harmonyActivities)
        put("lutronLink", lutronLink); put("lutronHost", lutronHost); put("nestLink", nestLink); put("hearthLink", hearthLink)
        put("washerLink", washerLink); put("waterHeaterLink", waterHeaterLink)
    }.toString()

    companion object {
        fun fromJson(s: String?): Config {
            val d = Config()
            if (s.isNullOrBlank()) return d
            return try {
                val j = JSONObject(s)
                Config(
                    theme = j.optString("theme", d.theme),
                    keepScreenOn = j.optBoolean("keepScreenOn", d.keepScreenOn),
                    immersive = j.optBoolean("immersive", d.immersive),
                    udmHost = j.optString("udmHost", d.udmHost),
                    protectApiKey = j.optString("protectApiKey", d.protectApiKey),
                    preferSnapshots = j.optBoolean("preferSnapshots", d.preferSnapshots),
                    rtspOverrides = j.optString("rtspOverrides", d.rtspOverrides),
                    primaryCams = j.optString("primaryCams", d.primaryCams),
                    autoCycleSec = j.optInt("autoCycleSec", d.autoCycleSec),
                    hueHost = j.optString("hueHost", d.hueHost),
                    hueKey = j.optString("hueKey", d.hueKey),
                    movieRooms = j.optString("movieRooms", d.movieRooms),
                    denonHost = j.optString("denonHost", d.denonHost),
                    denonInputs = j.optString("denonInputs", d.denonInputs),
                    harmonyHost = j.optString("harmonyHost", d.harmonyHost),
                    harmonyActivities = j.optString("harmonyActivities", d.harmonyActivities),
                    lutronLink = j.optString("lutronLink", d.lutronLink),
                    lutronHost = j.optString("lutronHost", d.lutronHost).ifBlank { d.lutronHost },
                    nestLink = j.optString("nestLink", d.nestLink),
                    hearthLink = j.optString("hearthLink", d.hearthLink),
                    washerLink = j.optString("washerLink", d.washerLink),
                    waterHeaterLink = j.optString("waterHeaterLink", d.waterHeaterLink),
                )
            } catch (e: Exception) { d }
        }
    }
}

object Prefs {
    private const val FILE = "home_command"
    private const val KEY = "config_v1"
    private const val KEY_VERSION = "protect_key_version"
    /** Bump when the baked-in Protect key changes so existing tablets pick it up once. */
    private const val CURRENT_KEY_VERSION = 2

    fun load(ctx: Context): Config {
        val sp = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        var c = Config.fromJson(sp.getString(KEY, null))
        val baked = BuildConfig.DEFAULT_PROTECT_KEY.trim()
        val saved = c.protectApiKey.trim()
        val migrated = sp.getInt(KEY_VERSION, 0)
        // v1.0 tablets may hold the rejected UniFi *cloud* key (prefix "IE9-"), which the Dream Machine answers with 401.
        val unusable = saved.isBlank() || saved.startsWith("IE9-")
        if (baked.isNotEmpty() && (migrated < CURRENT_KEY_VERSION || unusable)) {
            c = c.copy(protectApiKey = baked)
            sp.edit().putString(KEY, c.toJson()).putInt(KEY_VERSION, CURRENT_KEY_VERSION).apply()
        } else if (migrated < CURRENT_KEY_VERSION) {
            sp.edit().putInt(KEY_VERSION, CURRENT_KEY_VERSION).apply()
        }
        // Pre-fill the paired Hue Bridge username baked in at build time, only when none is saved.
        val bakedHue = BuildConfig.DEFAULT_HUE_APP.trim()
        if (bakedHue.isNotEmpty() && c.hueKey.isBlank()) {
            c = c.copy(hueKey = bakedHue)
            sp.edit().putString(KEY, c.toJson()).apply()
        }
        return c
    }

    fun save(ctx: Context, c: Config) { ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, c.toJson()).apply() }
}

/** "Label=VALUE" lines -> pairs (splits on the first '='). */
fun parsePairs(text: String): List<Pair<String, String>> = text.lines().mapNotNull { line ->
    val i = line.indexOf('=')
    if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
}.filter { it.first.isNotEmpty() && it.second.isNotEmpty() }

fun parseList(text: String): List<String> = text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

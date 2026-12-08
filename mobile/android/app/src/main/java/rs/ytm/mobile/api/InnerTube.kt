package rs.ytm.mobile.api

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import rs.ytm.mobile.auth.Account
import rs.ytm.mobile.data.arr
import rs.ytm.mobile.data.obj
import rs.ytm.mobile.data.objects
import rs.ytm.mobile.data.optStringOrNull
import rs.ytm.mobile.data.str
import java.io.IOException
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * YouTube Music's own InnerTube API, as desktop ytm-rs calls it (`ytmapi.rs`,
 * `innertube.rs`): the `WEB_REMIX` client for browsing, search and the library, and the
 * visionOS client for plain, unciphered audio streams.
 */
class InnerTube(context: Context, val account: Account) {
    companion object {
        const val ORIGIN = "https://music.youtube.com"
        const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
        const val VISION_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
        const val IOS_PRODUCER_UA = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
        private const val FALLBACK_VERSION = "1.20261006.10.00"
        private const val CONSENT = "SOCS=CAISAiAD"
        private const val REFRESH_MS = 24L * 3600 * 1000
        private val JSON = "application/json".toMediaType()
    }

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private val prefs = context.getSharedPreferences("innertube", Context.MODE_PRIVATE)
    private val webLock = Mutex()
    @Volatile private var version: String = prefs.getString("version", null) ?: FALLBACK_VERSION
    @Volatile private var visitor: String = prefs.getString("visitor", null) ?: ""
    @Volatile private var readAt: Long = prefs.getLong("at", 0)

    /** Song info language and country (hl, gl). */
    @Volatile var hl: String = java.util.Locale.getDefault().language.ifEmpty { "en" }
    @Volatile var gl: String = java.util.Locale.getDefault().country.ifEmpty { "US" }

    /** music.youtube.com's client version and an anonymous visitor ID, read from the page. */
    private suspend fun web(fresh: Boolean = false): Pair<String, String> = webLock.withLock {
        val stale = System.currentTimeMillis() - readAt > REFRESH_MS
        if (fresh || stale || visitor.isEmpty()) {
            runCatching { readWeb() }.onSuccess { (v, vis) ->
                version = v; visitor = vis; readAt = System.currentTimeMillis()
                prefs.edit().putString("version", v).putString("visitor", vis).putLong("at", readAt).apply()
            }
        }
        version to visitor
    }

    private suspend fun readWeb(): Pair<String, String> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(ORIGIN).header("User-Agent", WEB_UA).header("Cookie", CONSENT).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("music.youtube.com: HTTP ${resp.code}")
            val cookie = resp.headers("set-cookie").firstNotNullOfOrNull { c ->
                c.removePrefix("__Secure-YEC=").takeIf { c.startsWith("__Secure-YEC=") }?.substringBefore(';')?.takeIf { it.isNotEmpty() }
            }
            val html = resp.body.string()
            val vis = cookie ?: between(html, "\"VISITOR_DATA\":\"", "\"") ?: throw IOException("no visitor data on the page")
            val ver = between(html, "\"INNERTUBE_CLIENT_VERSION\":\"", "\"") ?: between(html, "\"INNERTUBE_CONTEXT_CLIENT_VERSION\":\"", "\"") ?: FALLBACK_VERSION
            ver to vis
        }
    }

    suspend fun visitorData(): String = web().second.ifEmpty { throw IOException("couldn't get a YouTube visitor ID") }

    /**
     * POST [body] to `/youtubei/v1/<endpoint>` as the WEB_REMIX client: as the signed-in
     * account when [auth] and there is one, otherwise anonymously.
     */
    suspend fun call(endpoint: String, body: JSONObject, auth: Boolean = true): JSONObject {
        var last: Exception? = null
        for ((i, wait) in listOf(0L, 500L, 1500L, 3000L).withIndex()) {
            if (wait > 0) kotlinx.coroutines.delay(wait)
            try {
                return callOnce(endpoint, body, auth, fresh = i == 3 || (last as? ApiError)?.status == 400)
            } catch (e: ApiError) {
                last = e
                if (e.status !in setOf(400, 403, 429, 500, 502, 503, 504)) throw e
            } catch (e: IOException) {
                last = e
            }
        }
        throw last ?: IOException("request failed")
    }

    private suspend fun callOnce(endpoint: String, body: JSONObject, auth: Boolean, fresh: Boolean): JSONObject {
        val (ver, vis0) = web(fresh)
        val session = if (auth) account.session() else null
        val vis = session?.visitorData ?: vis0
        val payload = JSONObject(body.toString())
        val given = body.optJSONObject("context")?.optJSONObject("client")
        val tz = TimeZone.getDefault()
        payload.put(
            "context",
            JSONObject()
                .put(
                    "client",
                    JSONObject()
                        .put("clientName", "WEB_REMIX")
                        .put("clientVersion", ver)
                        .put("platform", "DESKTOP")
                        .put("originalUrl", ORIGIN)
                        .put("visitorData", vis)
                        .put("hl", given?.optString("hl")?.ifEmpty { null } ?: hl)
                        .put("gl", given?.optString("gl")?.ifEmpty { null } ?: gl)
                        .put("timeZone", tz.id)
                        .put("utcOffsetMinutes", tz.getOffset(System.currentTimeMillis()) / 60000),
                )
                .put("request", JSONObject().put("useSsl", true))
                .put("user", JSONObject().put("lockedSafetyMode", false)),
        )
        val b = Request.Builder()
            .url("$ORIGIN/youtubei/v1/$endpoint?prettyPrint=false")
            .header("User-Agent", WEB_UA)
            .header("Origin", ORIGIN)
            .header("X-Origin", ORIGIN)
            .header("Referer", ORIGIN)
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", ver)
            .post(payload.toString().toRequestBody(JSON))
        if (vis.isNotEmpty()) b.header("X-Goog-Visitor-Id", vis)
        if (session != null) session.sign(b, ORIGIN) else b.header("Cookie", CONSENT)
        return withContext(Dispatchers.IO) {
            http.newCall(b.build()).execute().use { resp ->
                if (session != null) account.keep(resp.headers("set-cookie"))
                val text = resp.body.string()
                if (!resp.isSuccessful) {
                    val msg = runCatching { JSONObject(text).optJSONObject("error")?.optString("message") }.getOrNull()
                    throw ApiError(resp.code, msg ?: "")
                }
                JSONObject(text)
            }
        }
    }

    suspend fun callSignedIn(endpoint: String, body: JSONObject): JSONObject {
        if (account.session() == null) throw IOException("Sign in first")
        return call(endpoint, body, auth = true)
    }

    // ---- streams ----

    private data class Client(val name: String, val id: String, val version: String, val ua: String, val model: String, val os: String, val osVersion: String)

    private val visionOs = Client("VISIONOS", "101", "1.02", VISION_UA, "RealityDevice17,1", "visionOS", "26.5.23O471")
    private val iosProducer = Client("IOS_PRODUCER", "92", "0.147.945", IOS_PRODUCER_UA, "iPhone16,2", "iPhone", "18.3.2.22D82")

    /** A song's audio: a progressive file (Opus or AAC), and its HLS manifest as a fallback. */
    data class Stream(val url: String, val opus: Boolean, val durationMs: Long, val loudnessDb: Float?, val hlsManifest: String?, val ua: String)

    class Refused(val status: String, val reason: String) : IOException("$status: $reason")

    suspend fun audioStream(videoId: String, aacOnly: Boolean = false): Stream {
        val vis = visitorData()
        return try {
            pickAudio(player(videoId, vis, visionOs), visionOs.ua, aacOnly)
        } catch (e: Refused) {
            // Made for Kids songs: visionOS says they aren't available; iOS Producer plays them.
            pickAudio(player(videoId, vis, iosProducer), iosProducer.ua, aacOnly = true)
        }
    }

    private fun pickAudio(resp: JSONObject, ua: String, aacOnly: Boolean): Stream {
        val formats = resp.arr("streamingData.adaptiveFormats").objects()
        val itags = if (aacOnly) listOf(140, 139) else listOf(251, 140, 139)
        for (itag in itags) {
            val f = audioFormat(formats, itag) ?: continue
            val url = f.optStringOrNull("url") ?: continue
            return Stream(
                url = url,
                opus = itag == 251,
                durationMs = f.optString("approxDurationMs").toLongOrNull() ?: 0,
                loudnessDb = loudness(resp, f),
                hlsManifest = resp.str("streamingData.hlsManifestUrl"),
                ua = ua,
            )
        }
        val hls = resp.str("streamingData.hlsManifestUrl") ?: throw IOException("no audio stream in the player response")
        return Stream(hls, false, 0, null, hls, ua)
    }

    /** The URL of the HLS master playlist's AAC audio rendition (itag 234). */
    suspend fun hlsAudioPlaylist(master: String, ua: String): String = withContext(Dispatchers.IO) {
        val text = http.newCall(Request.Builder().url(master).header("User-Agent", ua).build()).execute().use { it.body.string() }
        val renditions = text.lineSequence().filter { it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") && it.contains("GROUP-ID=\"234\"") && it.contains("URI=\"") }.toList()
        val line = renditions.firstOrNull { it.contains("original") } ?: renditions.firstOrNull() ?: throw IOException("no AAC audio in the HLS manifest")
        line.substringAfter("URI=\"").substringBefore('"')
    }

    private fun audioFormat(formats: List<JSONObject>, itag: Int): JSONObject? {
        val same = formats.filter { it.optInt("itag") == itag }
        return same.firstOrNull { isOriginal(it.optString("xtags")) }
            ?: same.firstOrNull { it.optJSONObject("audioTrack")?.optBoolean("audioIsDefault") == true }
            ?: same.firstOrNull()
    }

    private fun isOriginal(xtags: String): Boolean {
        if (xtags.isEmpty()) return false
        val bytes = runCatching { android.util.Base64.decode(xtags.trimEnd('='), android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING) }.getOrNull() ?: return false
        val pair = "\u0005acont\u0012\u0008original".toByteArray(Charsets.ISO_8859_1)
        return (0..bytes.size - pair.size).any { i -> pair.indices.all { bytes[i + it] == pair[it] } }
    }

    private fun loudness(resp: JSONObject, f: JSONObject): Float? {
        if (f.has("loudnessDb")) return f.optDouble("loudnessDb").toFloat()
        val a = resp.obj("playerConfig.audioConfig") ?: return null
        val track = if (a.has("trackAbsoluteLoudnessLkfs")) a.optDouble("trackAbsoluteLoudnessLkfs") else if (a.has("perceptualLoudnessDb")) a.optDouble("perceptualLoudnessDb") else return null
        return (track - a.optDouble("loudnessTargetLkfs", -14.0)).toFloat()
    }

    private suspend fun player(videoId: String, vis: String, c: Client): JSONObject {
        val body = JSONObject()
            .put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject()
                        .put("clientName", c.name)
                        .put("clientVersion", c.version)
                        .put("deviceMake", "Apple")
                        .put("deviceModel", c.model)
                        .put("userAgent", c.ua)
                        .put("osName", c.os)
                        .put("osVersion", c.osVersion)
                        .put("hl", "en")
                        .put("gl", "US")
                        .put("visitorData", vis),
                ),
            )
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .header("User-Agent", c.ua)
            .header("X-YouTube-Client-Name", c.id)
            .header("X-YouTube-Client-Version", c.version)
            .header("X-Goog-Visitor-Id", vis)
            .header("Origin", "https://www.youtube.com")
            .post(body.toString().toRequestBody(JSON))
            .build()
        val resp = withContext(Dispatchers.IO) {
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw ApiError(r.code, "player")
                JSONObject(r.body.string())
            }
        }
        val status = resp.optJSONObject("playabilityStatus")
        if (status?.optString("status") != "OK") {
            throw Refused(status?.optString("status") ?: "UNPLAYABLE", status?.optString("reason") ?: "This song isn't available")
        }
        return resp
    }

    /** A blocking GET for small text (lyrics), with our user agent. */
    suspend fun getText(url: String, headers: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(url).header("User-Agent", "ytm-rs-mobile/0.1 (+https://github.com/grapedjuice/ytm-rs)")
        headers.forEach { (k, v) -> b.header(k, v) }
        http.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiError(r.code, url.substringBefore('?'))
            r.body.string()
        }
    }
}

class ApiError(val status: Int, val msg: String) : IOException("HTTP $status${if (msg.isNotEmpty()) ": $msg" else ""}")

private fun between(s: String, a: String, b: String): String? {
    val i = s.indexOf(a).takeIf { it >= 0 } ?: return null
    val start = i + a.length
    val end = s.indexOf(b, start).takeIf { it >= 0 } ?: return null
    return s.substring(start, end)
}

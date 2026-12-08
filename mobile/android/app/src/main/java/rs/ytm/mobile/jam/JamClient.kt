package rs.ytm.mobile.jam

import android.os.Handler
import android.os.Looper
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import rs.ytm.mobile.data.Track
import rs.ytm.mobile.data.isVideoId
import rs.ytm.mobile.data.objects
import rs.ytm.mobile.data.optStringOrNull
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Listen together ("Jam"): a room on desktop ytm-rs's relay (`server/`), speaking its
 * protocol (`src/jam.rs`), so phones and desktops share one room.
 *
 * No audio goes through the relay: every member streams the song from YouTube. The host
 * is the authority: it sends the queue and play state, and guests follow it. Guests'
 * requests go to the host, which applies them and sends the new state.
 */
object Jam {
    const val SERVER = "wss://ytm-rs-jam.grapedjuice.workers.dev"
    const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    const val CODE_LEN = 6

    fun shareLink(code: String) = "https://grapedjuice.github.io/ytm-rs/jam/?c=$code"

    fun newCode(): String {
        val r = java.security.SecureRandom()
        return (0 until CODE_LEN).map { ALPHABET[r.nextInt(ALPHABET.length)] }.joinToString("")
    }

    /** The code cleaned up, if valid: 6 characters, or Morphe Music's `JMAB-C234` form. */
    fun normalizeCode(code: String): String? {
        val c = code.filter { !it.isWhitespace() && it != '-' }.uppercase()
        val key = if (c.length == CODE_LEN + 2) c.removePrefix("JM").takeIf { it.length == CODE_LEN } ?: return null else c
        return key.takeIf { it.length == CODE_LEN && it.all { ch -> ch in ALPHABET } }
    }

    /** A room code in a link: `ytm-rs://jam/CODE` or the https share link. */
    fun codeInLink(text: String): String? {
        Regex("ytm-rs://jam/(?:\\?c=)?([A-Za-z0-9-]+)", RegexOption.IGNORE_CASE).find(text)?.let { return normalizeCode(it.groupValues[1]) }
        Regex("grapedjuice\\.github\\.io/ytm-rs/jam/?\\?c=([A-Za-z0-9-]+)", RegexOption.IGNORE_CASE).find(text)?.let { return normalizeCode(it.groupValues[1]) }
        return null
    }
}

data class Member(val id: String, val name: String)

data class QueueEntry(val id: String, val owner: String, val by: String?) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("owner", owner).put("by", by ?: JSONObject.NULL)

    companion object {
        fun new(owner: String, by: String?) = QueueEntry(UUID.randomUUID().toString(), owner, by)
        fun fromJson(o: JSONObject?) = o?.let { QueueEntry(it.optString("id"), it.optString("owner"), it.optStringOrNull("by")) }
    }
}

/** The host's queue and playback as sent to guests. `pos` is ms at the server's `ts`. */
data class RoomState(
    val queue: List<Track>,
    val index: Int,
    val by: Map<String, String>,
    val owner: Map<String, String>,
    val entries: List<QueueEntry?>,
    val vid: String,
    val pos: Long,
    val playing: Boolean,
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
            .put("t", "state")
            .put("queue", JSONArray(queue.map { it.toJson() }))
            .put("index", index)
            .put("by", JSONObject(by))
            .put("owner", JSONObject(owner))
            .put("vid", vid)
            .put("pos", pos)
            .put("playing", playing)
        if (entries.isNotEmpty()) o.put("entries", JSONArray(entries.map { it?.toJson() ?: JSONObject.NULL }))
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): RoomState? {
            val vid = o.optString("vid")
            if (vid.isNotEmpty() && !isVideoId(vid)) return null
            val queue = o.optJSONArray("queue").objects().map { peerTrack(Track.fromJson(it)) ?: return null }
            fun map(k: String) = o.optJSONObject(k)?.let { m -> m.keys().asSequence().associateWith { m.optString(it) } } ?: emptyMap()
            val ents = o.optJSONArray("entries")
            val entries = if (ents == null) emptyList() else (0 until ents.length()).map { QueueEntry.fromJson(ents.optJSONObject(it)) }
            return RoomState(queue, o.optInt("index"), map("by"), map("owner"), entries, vid, o.optLong("pos"), o.optBoolean("playing"))
        }
    }
}

data class Tick(val vid: String, val pos: Long, val playing: Boolean) {
    /** Position now, given that (locally) it was [pos] at [atElapsed] (elapsedRealtime). */
    fun positionAt(atElapsed: Long): Long = if (playing) pos + (android.os.SystemClock.elapsedRealtime() - atElapsed) else pos
}

/** What a guest asks the host: `{"k": "add" | "next" | "toggle" | "skip" | "prev" | "seek" | "jump", ...}`. */
sealed interface Cmd {
    data class Add(val track: Track) : Cmd
    data class Next(val track: Track) : Cmd
    data object Toggle : Cmd
    data object Skip : Cmd
    data object Prev : Cmd
    data class Seek(val pos: Long) : Cmd
    data class Jump(val index: Int) : Cmd

    fun toJson(): JSONObject = when (this) {
        is Add -> JSONObject().put("k", "add").put("track", track.toJson())
        is Next -> JSONObject().put("k", "next").put("track", track.toJson())
        Toggle -> JSONObject().put("k", "toggle")
        Skip -> JSONObject().put("k", "skip")
        Prev -> JSONObject().put("k", "prev")
        is Seek -> JSONObject().put("k", "seek").put("pos", pos)
        is Jump -> JSONObject().put("k", "jump").put("index", index)
    }

    companion object {
        fun fromJson(o: JSONObject?): Cmd? = when (o?.optString("k")) {
            "add" -> o.optJSONObject("track")?.let { peerTrack(Track.fromJson(it)) }?.let(::Add)
            "next" -> o.optJSONObject("track")?.let { peerTrack(Track.fromJson(it)) }?.let(::Next)
            "toggle" -> Toggle
            "skip" -> Skip
            "prev" -> Prev
            "seek" -> Seek(o.optLong("pos"))
            "jump" -> Jump(o.optInt("index"))
            else -> null
        }
    }
}

/**
 * A song from another member, who could send anything: only a YouTube video ID, and only
 * pictures from YouTube's own image hosts over https (as `jam.rs`'s `peer_track`).
 */
fun peerTrack(t: Track): Track? {
    if (!isVideoId(t.id) || (t.standsFor != null && !isVideoId(t.standsFor))) return null
    return t.copy(thumbs = t.thumbs.filter { youtubeImage(it.url) })
}

fun youtubeImage(url: String): Boolean {
    if (!url.startsWith("https://")) return false
    val host = url.removePrefix("https://").split('/', '?', '#').first()
    fun ours(d: String) = host == d || (host.endsWith(".$d"))
    return host.all { it.isLetterOrDigit() || it == '.' || it == '-' } && (ours("ytimg.com") || ours("googleusercontent.com") || ours("ggpht.com"))
}

/** Events from the room, delivered on the main thread. */
sealed interface JamEvent {
    data class Welcome(val you: String, val host: String, val control: Boolean, val queue: Boolean, val members: List<Member>) : JamEvent
    data class Members(val host: String, val members: List<Member>) : JamEvent
    data class Control(val on: Boolean, val queue: Boolean) : JamEvent
    /** [atElapsed]: when (elapsedRealtime) playback was at `state.pos`. */
    data class State(val state: RoomState, val atElapsed: Long) : JamEvent
    data class TickAt(val tick: Tick, val atElapsed: Long) : JamEvent
    data class Req(val from: String, val name: String, val cmd: Cmd) : JamEvent
    data class Notice(val text: String) : JamEvent
    data class Closed(val reason: String?) : JamEvent
    data object Reconnecting : JamEvent
}

/** One connection to a room, reconnecting when the network drops (as `jam.rs`'s `Conn`). */
class JamClient(
    private val http: OkHttpClient,
    val code: String,
    private var create: Boolean,
    private val name: String,
    private val onEvent: (JamEvent) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val client = http.newBuilder().pingInterval(0, TimeUnit.SECONDS).build()
    private var ws: WebSocket? = null
    private var left = false
    private var retries = 0
    private var startedAt = 0L

    /** Server clock minus ours (ms). */
    @Volatile private var offset = 0L
    private var bestRtt = Long.MAX_VALUE
    private var lastRx = 0L

    private fun emit(e: JamEvent) = main.post { if (!left || e is JamEvent.Closed) onEvent(e) }

    fun connect() {
        startedAt = System.currentTimeMillis()
        val url = "${Jam.SERVER.replace("wss://", "https://")}/jam/$code".toHttpUrl().newBuilder()
            .addQueryParameter("create", if (create) "1" else "0")
            .addQueryParameter("name", name)
            .addQueryParameter("v", "1")
            .build()
        val req = Request.Builder().url(url.toString().replace("https://", "wss://")).build()
        ws = client.newWebSocket(req, Listener())
        main.removeCallbacks(keepalive)
        main.postDelayed(keepalive, 25_000)
    }

    private val keepalive = object : Runnable {
        override fun run() {
            val s = ws ?: return
            if (lastRx > 0 && System.currentTimeMillis() - lastRx > 60_000) {
                s.cancel()
                return
            }
            s.send("ping")
            main.postDelayed(this, 25_000)
        }
    }

    private fun send(o: JSONObject) {
        ws?.send(o.toString())
    }

    fun sendState(s: RoomState) = send(s.toJson())
    fun sendTick(t: Tick) = send(JSONObject().put("t", "tick").put("vid", t.vid).put("pos", t.pos).put("playing", t.playing))
    fun setControl(on: Boolean, queue: Boolean) = send(JSONObject().put("t", "control").put("on", on).put("queue", queue))
    fun request(cmd: Cmd) = send(JSONObject().put("t", "req").put("cmd", cmd.toJson()))
    fun end() = send(JSONObject().put("t", "end"))

    fun leave() {
        if (left) return
        left = true
        main.removeCallbacks(keepalive)
        ws?.let {
            it.send("{\"t\":\"bye\"}")
            it.close(1000, "bye")
        }
        ws = null
    }

    /** When (elapsedRealtime) the server time [ts] was. */
    private fun localElapsed(ts: Long): Long {
        val age = (System.currentTimeMillis() + offset - ts).coerceIn(0, 60_000)
        return android.os.SystemClock.elapsedRealtime() - age
    }

    private fun syncPings(n: Int) {
        for (i in 0 until n) main.postDelayed({ send(JSONObject().put("t", "ping").put("c", System.currentTimeMillis())) }, 200L * (i + 1))
    }

    private inner class Listener : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (webSocket != ws) return
            lastRx = System.currentTimeMillis()
            if (text == "pong") return
            val m = runCatching { JSONObject(text) }.getOrNull() ?: return
            when (m.optString("t")) {
                "welcome" -> {
                    offset = m.optLong("now") - System.currentTimeMillis()
                    bestRtt = Long.MAX_VALUE
                    main.post { syncPings(5) }
                    create = false
                    retries = 0
                    emit(JamEvent.Welcome(m.optString("you"), m.optString("host"), m.optBoolean("control"), m.optBoolean("queue", true), members(m.optJSONArray("members"))))
                    m.optJSONObject("state")?.let { s -> RoomState.fromJson(s)?.let { emit(JamEvent.State(it, localElapsed(s.optLong("ts")))) } }
                    m.optJSONObject("tick")?.let { t -> emit(JamEvent.TickAt(tick(t) ?: return@let, localElapsed(t.optLong("ts")))) }
                }
                "members" -> emit(JamEvent.Members(m.optString("host"), members(m.optJSONArray("members"))))
                "control" -> emit(JamEvent.Control(m.optBoolean("on"), m.optBoolean("queue", true)))
                "state" -> RoomState.fromJson(m)?.let { emit(JamEvent.State(it, localElapsed(m.optLong("ts")))) }
                "tick" -> tick(m)?.let { emit(JamEvent.TickAt(it, localElapsed(m.optLong("ts")))) }
                "req" -> Cmd.fromJson(m.optJSONObject("cmd"))?.let { emit(JamEvent.Req(m.optString("from"), m.optString("name"), it)) }
                "pong" -> {
                    val c = m.optLong("c")
                    val rtt = System.currentTimeMillis() - c
                    if (rtt in 0 until bestRtt) {
                        bestRtt = rtt
                        offset = m.optLong("s") - (c + rtt / 2)
                    }
                }
                "error" -> {
                    val code = m.optString("code")
                    val msg = m.optStringOrNull("msg")
                    val text2 = when (code) {
                        "not_found" -> "No jam with that code. Check it and try again"
                        "taken" -> "That jam code is taken, try again"
                        "full" -> "That jam is full"
                        "rate" -> "Slow down a little"
                        "denied" -> msg?.replaceFirstChar { it.uppercase() } ?: "Only the host can do that"
                        else -> msg ?: code
                    }
                    if (code == "denied" || code == "rate" || code == "bad") emit(JamEvent.Notice(text2)) else {
                        left = true
                        emit(JamEvent.Closed(text2))
                        webSocket.close(1000, null)
                    }
                }
                "ended" -> {
                    left = true
                    emit(JamEvent.Closed("The host ended the jam"))
                    webSocket.close(1000, null)
                }
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(webSocket, "closed by server")

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dropped(webSocket, t.message ?: "connection failed")
    }

    private fun dropped(socket: WebSocket, why: String) {
        main.post {
            if (socket != ws || left) return@post
            ws = null
            // The room survives a few minutes without anyone in it: rejoin it.
            create = false
            if (System.currentTimeMillis() - startedAt > 120_000) retries = 0
            retries++
            if (retries > 6) {
                left = true
                onEvent(JamEvent.Closed("Lost the connection to the jam"))
                return@post
            }
            android.util.Log.w("jam", "connection dropped: $why")
            onEvent(JamEvent.Reconnecting)
            main.postDelayed({ if (!left) connect() }, 2000L * retries)
        }
    }

    private fun members(a: JSONArray?) = a.objects().map { Member(it.optString("id"), it.optString("name")) }

    private fun tick(o: JSONObject): Tick? {
        val vid = o.optString("vid")
        if (vid.isNotEmpty() && !isVideoId(vid)) return null
        return Tick(vid, o.optLong("pos"), o.optBoolean("playing"))
    }
}

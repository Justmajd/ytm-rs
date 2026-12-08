package rs.ytm.mobile.jam

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import rs.ytm.mobile.data.Track
import rs.ytm.mobile.playback.PlayerHub
import kotlin.math.abs

/**
 * Hosting or following a jam with the app's player, as desktop ytm-rs does in
 * `ui/jam.rs`: the host sends its queue and playhead, guests mirror them and ask the host
 * for changes.
 */
class JamController(private val hub: PlayerHub, private val http: OkHttpClient) {
    companion object {
        /** Guests further than this from the host jump to where the host is. */
        const val MAX_DRIFT_MS = 350L
        /** The host re-sends its position this often while playing. */
        const val TICK_EVERY_MS = 15_000L
        /** Songs before / after the current one sent to guests. */
        const val BEFORE = 20
        const val AFTER = 100
        /** Songs one guest may have waiting in the queue at once. */
        const val GUEST_WAITING = 5
    }

    enum class Status { Connecting, Connected, Reconnecting }

    data class Ui(
        val code: String,
        val host: Boolean,
        val you: String? = null,
        val hostId: String? = null,
        val members: List<Member> = emptyList(),
        val control: Boolean = false,
        val queueAllowed: Boolean = true,
        val status: Status = Status.Connecting,
    ) {
        val hostName get() = members.firstOrNull { it.id == hostId }?.name
    }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _ui = MutableStateFlow<Ui?>(null)
    val ui: StateFlow<Ui?> = _ui
    private val _closed = MutableStateFlow<String?>(null)
    /** Why the last jam ended, to show once. */
    val closed: StateFlow<String?> = _closed

    private var client: JamClient? = null
    private var changesJob: Job? = null

    /** Host: who added which queued song (track id → member). */
    private val entries = HashMap<String, QueueEntry>()

    /** Guest: the last known host playhead. */
    private var lastTick: Tick? = null
    private var lastTickAt = 0L
    private var lastCorrection = 0L

    val active get() = _ui.value != null
    val isGuest get() = _ui.value?.host == false

    fun host(name: String) = start(Jam.newCode(), create = true, name = name)

    fun join(code: String, name: String) = start(code, create = false, name = name)

    private fun start(code: String, create: Boolean, name: String) {
        stop(sendEnd = false)
        _closed.value = null
        _ui.value = Ui(code, host = create)
        entries.clear()
        client = JamClient(http, code, create, name.ifBlank { "Guest" }, ::onEvent).also { it.connect() }
    }

    /** Host: end it for everyone. Guest: leave. */
    fun stop(sendEnd: Boolean = true) {
        val c = client ?: return
        if (sendEnd && _ui.value?.host == true) c.end()
        c.leave()
        client = null
        changesJob?.cancel()
        main.removeCallbacks(ticker)
        hub.interceptor = null
        _ui.value = null
    }

    fun setControl(on: Boolean, queue: Boolean) {
        client?.setControl(on, queue)
    }

    fun dismissClosed() {
        _closed.value = null
    }

    private fun onEvent(e: JamEvent) {
        val ui = _ui.value ?: return
        when (e) {
            is JamEvent.Welcome -> {
                val isHost = e.you == e.host
                _ui.value = ui.copy(host = isHost, you = e.you, hostId = e.host, members = e.members, control = e.control, queueAllowed = e.queue, status = Status.Connected)
                becomeRole(isHost, wasHost = ui.host && ui.you != null)
                if (isHost) sendState()
            }
            is JamEvent.Members -> {
                val isHost = e.host == ui.you
                _ui.value = ui.copy(hostId = e.host, members = e.members, host = isHost)
                if (isHost && !ui.host) {
                    hub.say("You're the host now")
                    becomeRole(true, wasHost = false)
                    sendState()
                } else if (isHost && e.members.size > ui.members.size) {
                    // Someone joined: they get the state from the relay, but a fresh tick helps.
                    sendTick()
                }
            }
            is JamEvent.Control -> _ui.value = ui.copy(control = e.on, queueAllowed = e.queue)
            is JamEvent.State -> if (!ui.host) follow(e.state, e.atElapsed)
            is JamEvent.TickAt -> if (!ui.host) followTick(e.tick, e.atElapsed)
            is JamEvent.Req -> if (ui.host) apply(e.from, e.name, e.cmd)
            is JamEvent.Notice -> hub.say(e.text)
            JamEvent.Reconnecting -> _ui.value = ui.copy(status = Status.Reconnecting)
            is JamEvent.Closed -> {
                client = null
                changesJob?.cancel()
                main.removeCallbacks(ticker)
                hub.interceptor = null
                _ui.value = null
                _closed.value = e.reason
                e.reason?.let(hub::say)
            }
        }
    }

    private fun becomeRole(host: Boolean, wasHost: Boolean) {
        changesJob?.cancel()
        main.removeCallbacks(ticker)
        if (host) {
            hub.interceptor = null
            changesJob = scope.launch {
                hub.changes.collect { c ->
                    when (c) {
                        PlayerHub.Change.Seek -> sendTick()
                        else -> scheduleState()
                    }
                }
            }
            main.postDelayed(ticker, TICK_EVERY_MS)
        } else {
            hub.interceptor = guestInterceptor
            // Re-check drift as the guest's player gets going.
            changesJob = scope.launch {
                hub.changes.collect { if (it == PlayerHub.Change.Play || it == PlayerHub.Change.Track) main.postDelayed({ correctDrift(force = false) }, 600) }
            }
        }
    }

    // ---- host ----

    private val ticker = object : Runnable {
        override fun run() {
            if (hub.player.isPlaying) sendTick()
            main.postDelayed(this, TICK_EVERY_MS)
        }
    }

    private val stateRunnable = Runnable { sendState() }

    private fun scheduleState() {
        main.removeCallbacks(stateRunnable)
        main.postDelayed(stateRunnable, 150)
    }

    private fun window(): Pair<Int, List<Track>> {
        val q = hub.queue.value
        val order = hub.playOrder()
        val cur = order.indexOf(q.index).coerceAtLeast(0)
        val from = (cur - BEFORE).coerceAtLeast(0)
        val to = (cur + AFTER + 1).coerceAtMost(order.size)
        return from to order.subList(from, to).mapNotNull { q.tracks.getOrNull(it) }
    }

    private fun sendState() {
        val c = client ?: return
        val ui = _ui.value ?: return
        if (!ui.host) return
        val q = hub.queue.value
        val (from, tracks) = window()
        val order = hub.playOrder()
        val cur = order.indexOf(q.index).coerceAtLeast(0)
        val ents = tracks.map { entries[it.id] }
        val by = HashMap<String, String>()
        val owner = HashMap<String, String>()
        ents.forEachIndexed { i, e -> if (e != null) { e.by?.let { by[tracks[i].id] = it }; owner[tracks[i].id] = e.owner } }
        c.sendState(
            RoomState(
                queue = tracks,
                index = (cur - from).coerceAtLeast(0),
                by = by,
                owner = owner,
                entries = if (ents.any { it != null }) ents else emptyList(),
                vid = q.current?.id ?: "",
                pos = hub.player.currentPosition.coerceAtLeast(0),
                playing = hub.player.playWhenReady,
            ),
        )
    }

    private fun sendTick() {
        val ui = _ui.value ?: return
        if (!ui.host) return
        client?.sendTick(Tick(hub.queue.value.current?.id ?: "", hub.player.currentPosition.coerceAtLeast(0), hub.player.playWhenReady))
    }

    /** A guest's request, already allowed by the relay. */
    private fun apply(from: String, name: String, cmd: Cmd) {
        val ui = _ui.value ?: return
        when (cmd) {
            is Cmd.Add, is Cmd.Next -> {
                val track = if (cmd is Cmd.Add) cmd.track else (cmd as Cmd.Next).track
                if (from != ui.you) {
                    val waiting = upcoming().count { entries[it.id]?.owner == from }
                    if (waiting >= GUEST_WAITING) return hub.say("$name's queue is full ($GUEST_WAITING)")
                }
                entries[track.id] = QueueEntry.new(from, name)
                val p = hub.player
                val cur = p.currentMediaItemIndex
                val at = if (cmd is Cmd.Next) cur + 1 else {
                    // After the guest-added songs already waiting, so songs keep the order they were added in.
                    var i = cur + 1
                    while (i < p.mediaItemCount && hub.trackAt(i)?.let { entries.containsKey(it.id) } == true) i++
                    i
                }
                hub.insertRaw(at, track)
                hub.say(if (cmd is Cmd.Next) "$name queued “${track.title}” next" else "$name added “${track.title}”")
            }
            Cmd.Toggle -> hub.toggle()
            Cmd.Skip -> hub.next()
            Cmd.Prev -> hub.previous()
            is Cmd.Seek -> hub.seek(cmd.pos)
            is Cmd.Jump -> {
                val order = hub.playOrder()
                val q = hub.queue.value
                val cur = order.indexOf(q.index).coerceAtLeast(0)
                val from0 = (cur - BEFORE).coerceAtLeast(0)
                order.getOrNull(from0 + cmd.index)?.let(hub::jump)
            }
        }
    }

    private fun upcoming(): List<Track> {
        val q = hub.queue.value
        return q.tracks.drop(q.index + 1)
    }

    // ---- guest ----

    private val guestInterceptor = object : PlayerHub.Interceptor {
        private fun control(cmd: Cmd): Boolean {
            val ui = _ui.value ?: return false
            if (!ui.control) hub.say("Only the host can control playback") else client?.request(cmd)
            return true
        }

        override fun toggle() = control(Cmd.Toggle)
        override fun next() = control(Cmd.Skip)
        override fun prev() = control(Cmd.Prev)
        override fun seek(ms: Long) = control(Cmd.Seek(ms))
        override fun jump(index: Int) = control(Cmd.Jump(index))

        override fun add(track: Track, playNext: Boolean): Boolean {
            val ui = _ui.value ?: return false
            if (!ui.queueAllowed) {
                hub.say("The host turned off adding songs")
                return true
            }
            client?.request(if (playNext) Cmd.Next(track) else Cmd.Add(track))
            hub.say(if (playNext) "Playing next in the jam" else "Added to the jam")
            return true
        }

        /** Songs a guest plays go into the jam's queue. */
        override fun play(tracks: List<Track>, start: Int): Boolean {
            if (tracks.size > 1) {
                hub.say("In a jam, add songs one at a time")
                return true
            }
            return add(tracks[start.coerceIn(0, tracks.size - 1)], playNext = true)
        }

        override fun edit(): Boolean {
            hub.say("Only the host can change the jam's queue")
            return true
        }
    }

    private fun follow(s: RoomState, atElapsed: Long) {
        val p = hub.player
        val local = hub.queue.value
        val pos = if (s.playing) s.pos + (SystemClock.elapsedRealtime() - atElapsed) else s.pos
        lastTick = Tick(s.vid, s.pos, s.playing)
        lastTickAt = atElapsed
        if (s.queue.isEmpty()) {
            p.pause()
            return
        }
        val index = s.queue.indexOfFirst { it.id == s.vid }.takeIf { it >= 0 } ?: s.index.coerceIn(0, s.queue.size - 1)
        val sameQueue = local.tracks.map { it.id } == s.queue.map { it.id }
        if (!sameQueue) {
            val keep = local.current?.id == s.vid
            if (keep && local.tracks.isNotEmpty()) {
                // Keep the playing song (no gap): replace what's around it.
                val cur = p.currentMediaItemIndex
                if (cur + 1 < p.mediaItemCount) p.removeMediaItems(cur + 1, p.mediaItemCount)
                if (cur > 0) p.removeMediaItems(0, cur)
                s.queue.forEachIndexed { i, t -> if (i != index) hub.insertRaw(if (i < index) i else p.mediaItemCount, t) }
            } else {
                hub.setQueue(s.queue, index, pos, s.playing)
                p.shuffleModeEnabled = false
                return
            }
        } else if (p.currentMediaItemIndex != index) {
            p.seekTo(index, pos)
        }
        p.shuffleModeEnabled = false
        p.playWhenReady = s.playing
        if (p.playbackState == androidx.media3.common.Player.STATE_IDLE) p.prepare()
        correctDrift(force = true)
    }

    private fun followTick(t: Tick, atElapsed: Long) {
        lastTick = t
        lastTickAt = atElapsed
        val p = hub.player
        if (t.vid.isNotEmpty() && hub.queue.value.current?.id != t.vid) {
            val i = hub.queue.value.tracks.indexOfFirst { it.id == t.vid }
            if (i >= 0) p.seekTo(i, t.positionAt(atElapsed))
        }
        p.playWhenReady = t.playing
        correctDrift(force = true)
    }

    private fun correctDrift(force: Boolean) {
        if (!isGuest) return
        val t = lastTick ?: return
        val p = hub.player
        if (hub.queue.value.current?.id != t.vid) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastCorrection < 3000) return
        val want = t.positionAt(lastTickAt)
        if (abs(p.currentPosition - want) > MAX_DRIFT_MS) {
            lastCorrection = now
            p.seekTo(want)
        }
    }
}

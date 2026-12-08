package rs.ytm.mobile.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import rs.ytm.mobile.api.Music
import rs.ytm.mobile.data.Lyrics
import rs.ytm.mobile.data.Track
import rs.ytm.mobile.data.best
import kotlin.math.pow

/**
 * The player and its queue. One per app; the UI, the media session (notification, lock
 * screen, headphones) and the jam all go through it. Main thread only.
 */
@OptIn(UnstableApi::class)
class PlayerHub(context: Context, private val music: Music) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val resolver = StreamResolver(music.api)

    val player: ExoPlayer = run {
        val http = OkHttpDataSource.Factory(music.api.http)
        val source = DefaultMediaSourceFactory(ResolvingDataSource.Factory(http, resolver))
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(source)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
    }

    /** What a jam does with the listener's own actions (a guest asks the host instead). */
    interface Interceptor {
        fun toggle(): Boolean = false
        fun next(): Boolean = false
        fun prev(): Boolean = false
        fun seek(ms: Long): Boolean = false
        fun jump(index: Int): Boolean = false
        fun add(track: Track, playNext: Boolean): Boolean = false
        fun play(tracks: List<Track>, start: Int): Boolean = false
        fun edit(): Boolean = false
    }

    var interceptor: Interceptor? = null

    /** The player the media session sees: its buttons go through the hub too. */
    val sessionPlayer: Player = object : ForwardingPlayer(player) {
        override fun play() {
            if (player.playWhenReady || interceptor?.toggle() != true) super.play()
        }

        override fun pause() {
            if (!player.playWhenReady || interceptor?.toggle() != true) super.pause()
        }
        override fun seekToNext() = next()
        override fun seekToNextMediaItem() = next()
        override fun seekToPrevious() = previous()
        override fun seekToPreviousMediaItem() = previous()
        override fun seekTo(positionMs: Long) = seek(positionMs)
        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            if (mediaItemIndex == player.currentMediaItemIndex) seek(positionMs) else jump(mediaItemIndex)
        }
    }

    data class QueueState(val tracks: List<Track> = emptyList(), val index: Int = -1) {
        val current get() = tracks.getOrNull(index)
    }

    private val _queue = MutableStateFlow(QueueState())
    val queue: StateFlow<QueueState> = _queue
    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing
    private val _buffering = MutableStateFlow(false)
    val buffering: StateFlow<Boolean> = _buffering
    private val _shuffle = MutableStateFlow(false)
    val shuffle: StateFlow<Boolean> = _shuffle
    private val _repeat = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeat: StateFlow<Int> = _repeat
    private val _liked = MutableStateFlow<Boolean?>(null)
    val liked: StateFlow<Boolean?> = _liked
    private val _lyrics = MutableStateFlow<LyricsState>(LyricsState.None)
    val lyrics: StateFlow<LyricsState> = _lyrics
    private val _sleepAt = MutableStateFlow<Long?>(null)
    val sleepAt: StateFlow<Long?> = _sleepAt

    sealed interface LyricsState {
        data object None : LyricsState
        data object Loading : LyricsState
        data class Ready(val lyrics: Lyrics) : LyricsState
        data object Missing : LyricsState
    }

    /** Something changed that jam guests should see (host side). */
    enum class Change { Queue, Track, Play, Seek }

    private val _changes = MutableSharedFlow<Change>(extraBufferCapacity = 32)
    val changes: SharedFlow<Change> = _changes

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages
    fun say(msg: String) {
        _messages.tryEmit(msg)
    }

    /** Keep the queue going with YouTube Music's radio when it runs out. */
    var autoplay = true
    var normalize = true

    private var continuation: String? = null
    private var continuationPlaylist: String? = null
    private var fetchingMore = false
    private var lyricsBrowseId: String? = null
    private var metaJob: Job? = null
    private var sleepJob: Job? = null

    init {
        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                publishQueue()
                _changes.tryEmit(Change.Queue)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                publishQueue()
                onTrackChanged()
                _changes.tryEmit(Change.Track)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _playing.value = isPlaying
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                _changes.tryEmit(Change.Play)
            }

            override fun onPlaybackStateChanged(state: Int) {
                _buffering.value = state == Player.STATE_BUFFERING
                if (state == Player.STATE_ENDED) onQueueEnded()
            }

            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) _changes.tryEmit(Change.Seek)
            }

            override fun onShuffleModeEnabledChanged(enabled: Boolean) {
                _shuffle.value = enabled
                publishQueue()
            }

            override fun onRepeatModeChanged(mode: Int) {
                _repeat.value = mode
            }

            override fun onPlayerError(error: PlaybackException) = recover(error)
        })
    }

    // ---- queue building ----

    private fun item(t: Track, hls: Boolean = false): MediaItem {
        val meta = MediaMetadata.Builder()
            .setTitle(t.title)
            .setArtist(t.artistLine)
            .setAlbumTitle(t.album?.name)
            .setArtworkUri(t.thumbs.best(720)?.let(Uri::parse))
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .setExtras(Bundle().apply { putString("track", t.toJson().toString()) })
            .build()
        val b = MediaItem.Builder().setMediaId(t.id).setUri(if (hls) "ytmhls://${t.id}" else "ytm://${t.id}").setMediaMetadata(meta).setTag(t)
        if (hls) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        return b.build()
    }

    fun trackAt(i: Int): Track? {
        if (i < 0 || i >= player.mediaItemCount) return null
        val mi = player.getMediaItemAt(i)
        return mi.localConfiguration?.tag as? Track
            ?: mi.mediaMetadata.extras?.getString("track")?.let { runCatching { Track.fromJson(org.json.JSONObject(it)) }.getOrNull() }
    }

    /** The queue in play order (shuffle shows what plays next). */
    private fun orderedIndices(): List<Int> {
        val tl = player.currentTimeline
        if (tl.isEmpty) return emptyList()
        if (!player.shuffleModeEnabled) return (0 until tl.windowCount).toList()
        val out = mutableListOf<Int>()
        var i = tl.getFirstWindowIndex(true)
        while (i != C.INDEX_UNSET && out.size < tl.windowCount) {
            out.add(i)
            i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
        }
        return out
    }

    private fun publishQueue() {
        val tracks = (0 until player.mediaItemCount).mapNotNull { trackAt(it) }
        _queue.value = QueueState(tracks, player.currentMediaItemIndex.takeIf { tracks.isNotEmpty() } ?: -1)
    }

    /** The queue as the listener sees it: real indices, in play order. */
    fun playOrder(): List<Int> = orderedIndices()

    /** Replace the queue and play. */
    fun play(tracks: List<Track>, start: Int = 0, positionMs: Long = 0, continuation: String? = null, playlistId: String? = null, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        if (interceptor?.play(tracks, start) == true) return
        setQueue(tracks, start, positionMs, playWhenReady = true)
        player.shuffleModeEnabled = shuffle
        if (shuffle) player.seekTo(player.currentTimeline.getFirstWindowIndex(true).coerceAtLeast(0), 0)
        this.continuation = continuation
        this.continuationPlaylist = playlistId
    }

    /** Used by jam guests to mirror the host: no interception, no autoplay. */
    fun setQueue(tracks: List<Track>, start: Int, positionMs: Long, playWhenReady: Boolean) {
        player.setMediaItems(tracks.map { item(it) }, start.coerceIn(0, tracks.size - 1), positionMs)
        player.prepare()
        player.playWhenReady = playWhenReady
        continuation = null
        continuationPlaylist = null
    }

    /** A song, then its radio (as YouTube Music does when a song is tapped). */
    fun playRadio(track: Track) {
        if (interceptor?.play(listOf(track), 0) == true) return
        play(listOf(track))
        scope.launch {
            runCatching { music.radio(track.id) }.onSuccess { w ->
                if (queue.value.current?.id != track.id) return@onSuccess
                val rest = w.tracks.filter { it.id != track.id }
                w.tracks.firstOrNull { it.id == track.id }?.let { full -> if (track.title.isEmpty() || track.thumbs.isEmpty()) replaceAt(0, full) }
                player.addMediaItems(rest.map { item(it) })
                continuation = w.continuation
                continuationPlaylist = "RDAMVM${track.id}"
            }.onFailure { say("Couldn't load the radio: ${it.message}") }
        }
    }

    /** An album or playlist's queue, from YouTube Music's own "play" (OLAK…, PL…, RD…). */
    fun playPlaylist(playlistId: String, shuffle: Boolean = false, startVideoId: String? = null) {
        scope.launch {
            runCatching { music.next(startVideoId, playlistId, if (shuffle) "wAEB8gECKAE%3D" else null) }
                .onSuccess { w -> if (w.tracks.isNotEmpty()) play(w.tracks, w.tracks.indexOfFirst { it.id == startVideoId }.coerceAtLeast(0), continuation = w.continuation, playlistId = playlistId) }
                .onFailure { say("Couldn't play: ${it.message}") }
        }
    }

    private fun replaceAt(i: Int, t: Track) {
        if (i < player.mediaItemCount) player.replaceMediaItem(i, item(t))
    }

    fun playNext(t: Track) {
        if (interceptor?.add(t, playNext = true) == true) return
        if (player.mediaItemCount == 0) return play(listOf(t))
        player.addMediaItem(player.currentMediaItemIndex + 1, item(t))
        say("Playing next")
    }

    fun addToQueue(t: Track) {
        if (interceptor?.add(t, playNext = false) == true) return
        if (player.mediaItemCount == 0) return play(listOf(t))
        player.addMediaItem(item(t))
        say("Added to queue")
    }

    fun addAll(tracks: List<Track>) {
        if (player.mediaItemCount == 0) return play(tracks)
        player.addMediaItems(tracks.map { item(it) })
        say("Added ${tracks.size} songs to the queue")
    }

    /** Insert without going through a jam (the host applying a guest's request). */
    fun insertRaw(at: Int, t: Track) {
        if (player.mediaItemCount == 0) setQueue(listOf(t), 0, 0, true) else player.addMediaItem(at.coerceIn(0, player.mediaItemCount), item(t))
    }

    fun removeAt(i: Int) {
        if (interceptor?.edit() == true) return
        if (i in 0 until player.mediaItemCount) player.removeMediaItem(i)
    }

    fun move(from: Int, to: Int) {
        if (interceptor?.edit() == true) return
        if (from in 0 until player.mediaItemCount && to in 0 until player.mediaItemCount) player.moveMediaItem(from, to)
    }

    fun clearUpcoming() {
        if (interceptor?.edit() == true) return
        val cur = player.currentMediaItemIndex
        if (cur + 1 < player.mediaItemCount) player.removeMediaItems(cur + 1, player.mediaItemCount)
        continuation = null
    }

    // ---- transport ----

    fun toggle() {
        if (interceptor?.toggle() == true) return
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0, 0)
        if (player.isPlaying) player.pause() else {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }

    fun next() {
        if (interceptor?.next() == true) return
        if (player.hasNextMediaItem()) player.seekToNextMediaItem() else onQueueEnded(force = true)
    }

    fun previous() {
        if (interceptor?.prev() == true) return
        if (player.currentPosition > 3000 || !player.hasPreviousMediaItem()) player.seekTo(0) else player.seekToPreviousMediaItem()
    }

    fun seek(ms: Long) {
        if (interceptor?.seek(ms) == true) return
        player.seekTo(ms.coerceAtLeast(0))
    }

    fun jump(index: Int) {
        if (interceptor?.jump(index) == true) return
        if (index in 0 until player.mediaItemCount) {
            player.seekTo(index, 0)
            player.play()
        }
    }

    fun toggleShuffle() {
        if (interceptor?.edit() == true) return
        player.shuffleModeEnabled = !player.shuffleModeEnabled
    }

    fun cycleRepeat() {
        player.repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun setSleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        if (minutes == null) {
            _sleepAt.value = null
            return
        }
        val at = System.currentTimeMillis() + minutes * 60_000L
        _sleepAt.value = at
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            player.pause()
            _sleepAt.value = null
            say("Sleep timer: paused")
        }
    }

    // ---- per-song work ----

    private fun onTrackChanged() {
        val t = queue.value.current ?: return
        applyLoudness(t.id)
        _liked.value = null
        _lyrics.value = LyricsState.None
        lyricsBrowseId = null
        metaJob?.cancel()
        metaJob = scope.launch {
            // The next song's stream, ahead of time.
            trackAt(player.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET } ?: -1)?.let { n -> launch(Dispatchers.IO) { resolver.prefetch(n.id) } }
            val w = runCatching { music.next(t.id) }.getOrNull()
            lyricsBrowseId = w?.lyricsBrowseId
            _liked.value = w?.liked
            // Songs from links and the jam may come without their details.
            if (t.title.isEmpty() || t.thumbs.isEmpty()) w?.tracks?.firstOrNull { it.id == t.id }?.let { full ->
                val i = player.currentMediaItemIndex
                if (trackAt(i)?.id == t.id) replaceAt(i, full.copy(album = full.album ?: t.album))
            }
            fetchMoreIfNeeded()
        }
    }

    fun loadLyrics() {
        val t = queue.value.current ?: return
        if (_lyrics.value is LyricsState.Ready || _lyrics.value == LyricsState.Loading) return
        _lyrics.value = LyricsState.Loading
        scope.launch {
            val browse = lyricsBrowseId ?: runCatching { music.next(t.id).lyricsBrowseId }.getOrNull()
            val l = runCatching { music.lyrics(t, browse) }.getOrNull()
            if (queue.value.current?.id == t.id) _lyrics.value = if (l != null) LyricsState.Ready(l) else LyricsState.Missing
        }
    }

    fun toggleLike() {
        val t = queue.value.current ?: return
        if (music.account.session() == null) return say("Sign in to like songs")
        val now = !(liked.value ?: false)
        _liked.value = now
        scope.launch {
            runCatching { music.like(t.standsFor ?: t.id, now) }.onSuccess { say(if (now) "Added to Liked music" else "Removed from Liked music") }.onFailure {
                _liked.value = !now
                say("Couldn't update the like: ${it.message}")
            }
        }
    }

    private fun applyLoudness(id: String) {
        val db = if (normalize) resolver.loudness(id) else null
        // Turn loud songs down to YouTube's target; never boost (it would clip).
        player.volume = if (db != null && db > 0) 10f.pow(-db / 20f).coerceIn(0.2f, 1f) else 1f
    }

    private fun fetchMoreIfNeeded() {
        val token = continuation ?: return
        if (fetchingMore || player.mediaItemCount - player.currentMediaItemIndex > 5) return
        fetchingMore = true
        scope.launch {
            runCatching { music.next(null, continuationPlaylist, continuation = token) }.onSuccess { w ->
                val have = queue.value.tracks.map { it.id }.toSet()
                player.addMediaItems(w.tracks.filter { it.id !in have }.map { item(it) })
                continuation = w.continuation
            }
            fetchingMore = false
        }
    }

    private fun onQueueEnded(force: Boolean = false) {
        if (interceptor != null) return
        val last = queue.value.tracks.lastOrNull() ?: return
        if (!autoplay && !force) return
        if (continuation != null) return fetchMoreIfNeeded()
        scope.launch {
            runCatching { music.radio(last.id) }.onSuccess { w ->
                val have = queue.value.tracks.map { it.id }.toSet()
                val more = w.tracks.filter { it.id !in have }
                if (more.isEmpty()) return@onSuccess
                val at = player.mediaItemCount
                player.addMediaItems(more.map { item(it) })
                continuation = w.continuation
                continuationPlaylist = "RDAMVM${last.id}"
                player.seekTo(at, 0)
                player.prepare()
                player.play()
            }
        }
    }

    private var lastRecover: Pair<String, Int>? = null

    /** A file URL refused (cut off, expired): try its HLS, then fresh URLs, then skip. */
    private fun recover(error: PlaybackException) {
        val i = player.currentMediaItemIndex
        val t = trackAt(i) ?: return
        val uri = player.currentMediaItem?.localConfiguration?.uri?.scheme
        val tries = if (lastRecover?.first == t.id) lastRecover!!.second + 1 else 1
        lastRecover = t.id to tries
        val pos = player.currentPosition
        when {
            tries == 1 && uri == "ytm" -> player.replaceMediaItem(i, item(t, hls = true))
            tries == 2 -> {
                resolver.forget(t.id)
                player.replaceMediaItem(i, item(t))
            }
            else -> {
                val reason = (error.cause as? rs.ytm.mobile.api.InnerTube.Refused)?.reason ?: error.cause?.message ?: error.errorCodeName
                say("Can't play “${t.title}”: $reason")
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.play()
                }
                return
            }
        }
        player.seekTo(i, pos)
        player.prepare()
        player.play()
    }

    fun release() {
        player.release()
    }
}

package rs.ytm.mobile.playback

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import kotlinx.coroutines.runBlocking
import rs.ytm.mobile.api.InnerTube
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Turns the queue's `ytm://<videoId>` and `ytmhls://<videoId>` URIs into googlevideo
 * URLs when ExoPlayer opens them, so a long queue costs nothing until a song plays.
 * Resolved streams are kept a few hours (their URLs expire after about six).
 */
@UnstableApi
class StreamResolver(private val api: InnerTube) : ResolvingDataSource.Resolver {
    private class Entry(val stream: InnerTube.Stream, val at: Long, var hlsAudio: String? = null)

    private val cache = ConcurrentHashMap<String, Entry>()
    private val ttl = 4L * 3600 * 1000

    /** dB above YouTube's loudness target, once the song's stream is known. */
    fun loudness(videoId: String): Float? = cache[videoId]?.stream?.loudnessDb

    fun forget(videoId: String) {
        cache.remove(videoId)
    }

    private fun entry(id: String): Entry {
        cache[id]?.takeIf { System.currentTimeMillis() - it.at < ttl }?.let { return it }
        val s = runBlocking { api.audioStream(id) }
        return Entry(s, System.currentTimeMillis()).also { cache[id] = it }
    }

    /** Fetch ahead of time, so the next song starts at once. */
    suspend fun prefetch(id: String) {
        if (cache[id]?.let { System.currentTimeMillis() - it.at < ttl } == true) return
        runCatching { api.audioStream(id) }.onSuccess { cache[id] = Entry(it, System.currentTimeMillis()) }
    }

    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val uri = dataSpec.uri
        return when (uri.scheme) {
            "ytm" -> {
                val id = uri.host ?: throw IOException("no video id")
                val e = entry(id)
                dataSpec.buildUpon().setUri(Uri.parse(e.stream.url)).setHttpRequestHeaders(mapOf("User-Agent" to e.stream.ua)).build()
            }
            "ytmhls" -> {
                val id = uri.host ?: throw IOException("no video id")
                val e = entry(id)
                val audio = e.hlsAudio ?: run {
                    val master = e.stream.hlsManifest ?: throw IOException("no HLS stream for this song")
                    runBlocking { api.hlsAudioPlaylist(master, e.stream.ua) }.also { e.hlsAudio = it }
                }
                dataSpec.buildUpon().setUri(Uri.parse(audio)).setHttpRequestHeaders(mapOf("User-Agent" to e.stream.ua)).build()
            }
            else -> dataSpec
        }
    }
}

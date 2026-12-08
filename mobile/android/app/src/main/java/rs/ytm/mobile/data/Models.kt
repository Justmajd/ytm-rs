package rs.ytm.mobile.data

import org.json.JSONArray
import org.json.JSONObject

/** A picture YouTube Music sends, in one of several sizes. */
data class Thumb(val url: String, val width: Int, val height: Int) {
    fun toJson(): JSONObject = JSONObject().put("url", url).put("width", width).put("height", height)

    companion object {
        fun fromJson(o: JSONObject) = Thumb(o.optString("url"), o.optInt("width"), o.optInt("height"))
    }
}

/** A name, clickable when it has a browse id (an artist's channel, an album). */
data class Link(val name: String, val id: String? = null) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("id", id ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject) = Link(o.optString("name"), o.optStringOrNull("id"))
    }
}

/**
 * A song or video. Serialized exactly like desktop ytm-rs's `model::Track`, since jam
 * rooms pass these between phones and desktops.
 */
data class Track(
    val id: String,
    val title: String,
    val artists: List<Link> = emptyList(),
    val album: Link? = null,
    /** Seconds. */
    val duration: Int? = null,
    val thumbs: List<Thumb> = emptyList(),
    val trackNr: Int? = null,
    val plays: Long? = null,
    val musicVideo: Boolean = false,
    val video: Boolean = false,
    val explicit: Boolean = false,
    val standsFor: String? = null,
) {
    val artistLine: String get() = artists.joinToString(", ") { it.name }

    fun toJson(): JSONObject {
        val o = JSONObject()
            .put("id", id)
            .put("title", title)
            .put("artists", JSONArray(artists.map { it.toJson() }))
            .put("album", album?.toJson() ?: JSONObject.NULL)
            .put("duration", duration ?: JSONObject.NULL)
            .put("thumbs", JSONArray(thumbs.map { it.toJson() }))
            .put("track_nr", trackNr ?: JSONObject.NULL)
            .put("plays", plays ?: JSONObject.NULL)
        if (musicVideo) o.put("music_video", true)
        if (video) o.put("video", true)
        if (explicit) o.put("explicit", true)
        if (standsFor != null) o.put("stands_for", standsFor)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): Track = Track(
            id = o.optString("id"),
            title = o.optString("title"),
            artists = o.optJSONArray("artists").objects().map(Link::fromJson),
            album = o.optJSONObject("album")?.let(Link::fromJson),
            duration = if (o.isNull("duration") || !o.has("duration")) null else o.optInt("duration"),
            thumbs = o.optJSONArray("thumbs").objects().map(Thumb::fromJson),
            trackNr = if (o.isNull("track_nr") || !o.has("track_nr")) null else o.optInt("track_nr"),
            plays = if (o.isNull("plays") || !o.has("plays")) null else o.optLong("plays"),
            musicVideo = o.optBoolean("music_video"),
            video = o.optBoolean("video"),
            explicit = o.optBoolean("explicit"),
            standsFor = o.optStringOrNull("stands_for"),
        )
    }
}

/** The best picture for a square of [px] pixels: YouTube's image URLs take a size. */
fun List<Thumb>.best(px: Int = 544): String? {
    val t = maxByOrNull { it.width } ?: return null
    val url = t.url
    // googleusercontent / ggpht: "=w120-h120-l90-rj" picks the size.
    val sized = Regex("=w\\d+-h\\d+").find(url)
    return when {
        sized != null -> url.replaceRange(sized.range, "=w$px-h$px")
        url.contains("i.ytimg.com/vi/") -> url.replace(Regex("/(default|mqdefault|hqdefault|sddefault)\\.jpg"), "/hqdefault.jpg")
        else -> url
    }
}

enum class ItemKind { Song, Video, Album, Single, Ep, Artist, Playlist, Podcast, Episode, Station }

/** A card or row in a shelf: anything that opens or plays. */
data class Item(
    val kind: ItemKind,
    val title: String,
    val subtitle: String,
    val thumbs: List<Thumb>,
    /** Browse id for albums, artists, playlists. */
    val browseId: String? = null,
    /** Plays as a queue (albums, playlists): its playlist id. */
    val playlistId: String? = null,
    /** For songs and videos. */
    val track: Track? = null,
    /** Explore's mood/genre chips open a browse page with params. */
    val params: String? = null,
) {
    val isSong get() = track != null
}

/** A titled row of items (home, explore, an artist's page). */
data class Shelf(val title: String, val items: List<Item>, val strapline: String? = null, val moreBrowseId: String? = null, val moreParams: String? = null) {
    /** Songs read better as a list than as cards. */
    val isSongList get() = items.isNotEmpty() && items.all { it.isSong && !(it.track?.video ?: false) }
}

data class HomeFeed(val chips: List<Pair<String, String>>, val shelves: List<Shelf>, val continuation: String?)

data class AlbumPage(
    val browseId: String,
    val title: String,
    val kind: String,
    val year: String?,
    val artists: List<Link>,
    val thumbs: List<Thumb>,
    val description: String?,
    val tracks: List<Track>,
    val playlistId: String?,
    val other: List<Shelf>,
)

data class ArtistPage(
    val browseId: String,
    val name: String,
    val description: String?,
    val thumbs: List<Thumb>,
    val subscribers: String?,
    val shelves: List<Shelf>,
    val shufflePlaylist: String?,
    val radioPlaylist: String?,
)

data class PlaylistPage(
    val id: String,
    val title: String,
    val author: String?,
    val subtitle: String?,
    val thumbs: List<Thumb>,
    val tracks: List<Track>,
    val continuation: String?,
    val editable: Boolean,
)

data class SearchResults(val top: Item?, val shelves: List<Shelf>)

/** One line of lyrics; [startMs] null for unsynced lyrics. */
data class LyricLine(val startMs: Long?, val text: String)

data class Lyrics(val lines: List<LyricLine>, val source: String) {
    val synced get() = lines.any { it.startMs != null }
}

// ---- org.json helpers ----

fun JSONArray?.objects(): List<JSONObject> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { optJSONObject(it) }
}

fun JSONObject.optStringOrNull(key: String): String? = if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() } else null

/** Walks `a.b.0.c`-style paths; numbers index arrays. */
fun JSONObject.at(path: String): Any? {
    var cur: Any? = this
    for (part in path.split('.')) {
        cur = when (cur) {
            is JSONObject -> if (cur.has(part)) cur.get(part) else return null
            is JSONArray -> part.toIntOrNull()?.let { if (it < cur.length()) cur.get(it) else null } ?: return null
            else -> return null
        }
    }
    return if (cur == JSONObject.NULL) null else cur
}

fun JSONObject.obj(path: String): JSONObject? = at(path) as? JSONObject
fun JSONObject.arr(path: String): JSONArray? = at(path) as? JSONArray
fun JSONObject.str(path: String): String? = (at(path) as? String)

/** The text of a `{ runs: [...] }` or `{ simpleText }` object. */
fun JSONObject?.text(): String? {
    if (this == null) return null
    optStringOrNull("simpleText")?.let { return it }
    val runs = optJSONArray("runs") ?: return null
    return runs.objects().joinToString("") { it.optString("text") }.takeIf { it.isNotEmpty() }
}

fun isVideoId(id: String?) = id != null && id.length == 11 && id.all { it.isLetterOrDigit() && it.code < 128 || it == '-' || it == '_' }

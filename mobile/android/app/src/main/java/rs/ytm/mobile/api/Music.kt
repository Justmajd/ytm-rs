package rs.ytm.mobile.api

import org.json.JSONArray
import org.json.JSONObject
import rs.ytm.mobile.auth.Account
import rs.ytm.mobile.data.AlbumPage
import rs.ytm.mobile.data.ArtistPage
import rs.ytm.mobile.data.HomeFeed
import rs.ytm.mobile.data.Item
import rs.ytm.mobile.data.ItemKind
import rs.ytm.mobile.data.Link
import rs.ytm.mobile.data.LyricLine
import rs.ytm.mobile.data.Lyrics
import rs.ytm.mobile.data.PlaylistPage
import rs.ytm.mobile.data.SearchResults
import rs.ytm.mobile.data.Shelf
import rs.ytm.mobile.data.Track
import rs.ytm.mobile.data.arr
import rs.ytm.mobile.data.obj
import rs.ytm.mobile.data.objects
import rs.ytm.mobile.data.optStringOrNull
import rs.ytm.mobile.data.str
import rs.ytm.mobile.data.text
import java.net.URLEncoder

enum class SearchFilter(val label: String, val params: String?) {
    All("All", null),
    Songs("Songs", "EgWKAQIIAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
    Videos("Videos", "EgWKAQIQAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
    Albums("Albums", "EgWKAQIYAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
    Artists("Artists", "EgWKAQIgAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
    Playlists("Playlists", "EgeKAQQoADgBahIQAxAEEAkQDhAKEAUQERAQEBU%3D"),
    Podcasts("Podcasts", "EgWKAQJQAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
}

/** What the player's "Up next" gives: the queue, and where its lyrics and related live. */
data class WatchNext(val tracks: List<Track>, val continuation: String?, val lyricsBrowseId: String?, val relatedBrowseId: String?, val playlistId: String?, val liked: Boolean? = null)

/** YouTube Music, as the app uses it. Mirrors the calls desktop ytm-rs makes in `ytm.rs`. */
class Music(val api: InnerTube, val account: Account) {
    private fun body() = JSONObject()

    // ---- home & explore ----

    suspend fun home(chipParams: String? = null): HomeFeed {
        val b = body().put("browseId", "FEmusic_home")
        if (chipParams != null) b.put("params", chipParams)
        val v = api.call("browse", b)
        val section = v.obj("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer")
        val chips = section?.obj("header.chipCloudRenderer")?.optJSONArray("chips").objects().mapNotNull { c ->
            val r = c.optJSONObject("chipCloudChipRenderer") ?: return@mapNotNull null
            val text = r.obj("text").text() ?: return@mapNotNull null
            val params = r.str("navigationEndpoint.browseEndpoint.params") ?: return@mapNotNull null
            text to params
        }
        return HomeFeed(chips, Parse.shelves(section?.optJSONArray("contents")), Parse.continuationToken(section?.optJSONArray("continuations")))
    }

    suspend fun homeMore(token: String): Pair<List<Shelf>, String?> {
        val v = api.call("browse", body().put("continuation", token))
        val c = v.obj("continuationContents.sectionListContinuation")
        return Parse.shelves(c?.optJSONArray("contents")) to Parse.continuationToken(c?.optJSONArray("continuations"))
    }

    suspend fun explore(): List<Shelf> {
        val v = api.call("browse", body().put("browseId", "FEmusic_explore"))
        val shelves = Parse.shelves(v.arr("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents"))
        return shelves.filter { s -> s.items.none { it.params != null } || s.title.isNotEmpty() }
    }

    suspend fun moods(): List<Shelf> {
        val v = api.call("browse", body().put("browseId", "FEmusic_moods_and_genres"))
        return Parse.shelves(v.arr("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents"))
    }

    /** Any browse page made of shelves: a mood, a genre, charts, an artist's "See all". */
    suspend fun browseShelves(browseId: String, params: String?): Pair<String, List<Shelf>> {
        val b = body().put("browseId", browseId)
        if (params != null) b.put("params", params)
        val v = api.call("browse", b)
        val title = v.obj("header.musicHeaderRenderer.title").text() ?: v.obj("header.musicImmersiveHeaderRenderer.title").text()
            ?: Parse.findFirst(v.optJSONObject("header"), "title").text() ?: ""
        val lists = Parse.findAll(v.optJSONObject("contents"), "sectionListRenderer").flatMap { Parse.shelves(it.optJSONArray("contents")) }
        return title to lists
    }

    // ---- search ----

    suspend fun suggestions(input: String): List<String> {
        if (input.isBlank()) return emptyList()
        val v = api.call("music/get_search_suggestions", body().put("input", input))
        return Parse.findAll(v, "searchSuggestionRenderer").mapNotNull { it.obj("suggestion").text() }.take(8)
    }

    suspend fun search(query: String, filter: SearchFilter = SearchFilter.All): SearchResults {
        val b = body().put("query", query)
        if (filter.params != null) b.put("params", filter.params)
        val v = api.call("search", b)
        val contents = v.arr("contents.tabbedSearchResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents")
        val top = contents.objects().firstNotNullOfOrNull { it.optJSONObject("musicCardShelfRenderer") }
        val topItem = top?.let(Parse::cardShelf)
        val topExtra = top?.optJSONArray("contents").objects().mapNotNull { c -> c.optJSONObject("musicResponsiveListItemRenderer")?.let { Parse.responsive(it) } }
        val shelves = buildList {
            if (topExtra.isNotEmpty()) add(Shelf("", topExtra))
            addAll(Parse.shelves(contents))
        }
        return SearchResults(topItem, shelves)
    }

    // ---- pages ----

    suspend fun album(browseId: String): AlbumPage {
        val v = api.call("browse", body().put("browseId", browseId))
        val header = Parse.findFirst(v, "musicResponsiveHeaderRenderer") ?: Parse.findFirst(v, "musicDetailHeaderRenderer") ?: JSONObject()
        val title = header.obj("title").text() ?: ""
        val subRuns = header.obj("subtitle")?.optJSONArray("runs").objects().map { it.optString("text") }
        val kind = subRuns.firstOrNull() ?: "Album"
        val year = subRuns.firstOrNull { it.matches(Regex("\\d{4}")) }
        val artistRuns = (header.obj("straplineTextOne") ?: header.obj("subtitle"))?.optJSONArray("runs").objects()
        val artists = artistRuns.mapNotNull { r ->
            val id = r.str("navigationEndpoint.browseEndpoint.browseId")
            if (id != null) Link(r.optString("text"), id) else null
        }.ifEmpty { artistRuns.firstOrNull()?.let { listOf(Link(it.optString("text"))) } ?: emptyList() }
        val th = Parse.thumbs(header.optJSONObject("thumbnail"))
        val description = Parse.findFirst(header, "musicDescriptionShelfRenderer")?.obj("description").text() ?: header.obj("description").text()
        val albumLink = Link(title, browseId)
        val shelfRows = Parse.findAll(v, "musicShelfRenderer").firstOrNull()?.optJSONArray("contents").objects()
        val tracks = shelfRows.mapNotNull { it.optJSONObject("musicResponsiveListItemRenderer")?.let { r -> Parse.responsive(r, artists, albumLink, th)?.track } }
            .map { it.copy(album = it.album ?: albumLink, thumbs = it.thumbs.ifEmpty { th }) }
        val playlistId = Regex("\"playlistId\":\"(OLAK5uy_[^\"]+)\"").find(v.toString())?.groupValues?.get(1)
        val other = Parse.findAll(v, "musicCarouselShelfRenderer").mapNotNull { Parse.shelf(JSONObject().put("musicCarouselShelfRenderer", it)) }
        return AlbumPage(browseId, title, kind, year, artists, th, description, tracks, playlistId, other)
    }

    suspend fun artist(browseId: String): ArtistPage {
        val v = api.call("browse", body().put("browseId", browseId))
        val h = v.obj("header.musicImmersiveHeaderRenderer") ?: v.obj("header.musicVisualHeaderRenderer") ?: Parse.findFirst(v.optJSONObject("header"), "musicResponsiveHeaderRenderer") ?: JSONObject()
        val name = h.obj("title").text() ?: ""
        val th = Parse.thumbs(h.optJSONObject("thumbnail")).ifEmpty { Parse.thumbs(h.optJSONObject("foregroundThumbnail")) }
        val contents = v.arr("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents")
        val about = contents.objects().firstNotNullOfOrNull { it.optJSONObject("musicDescriptionShelfRenderer")?.obj("description").text() }
        return ArtistPage(
            browseId = browseId,
            name = name,
            description = about ?: h.obj("description").text(),
            thumbs = th,
            subscribers = h.obj("subscriptionButton.subscribeButtonRenderer.subscriberCountText").text(),
            shelves = Parse.shelves(contents),
            shufflePlaylist = h.str("playButton.buttonRenderer.navigationEndpoint.watchEndpoint.playlistId"),
            radioPlaylist = h.str("startRadioButton.buttonRenderer.navigationEndpoint.watchPlaylistEndpoint.playlistId")
                ?: h.str("startRadioButton.buttonRenderer.navigationEndpoint.watchEndpoint.playlistId"),
        )
    }

    suspend fun playlist(playlistId: String): PlaylistPage {
        val browseId = if (playlistId.startsWith("VL") || playlistId.startsWith("FE")) playlistId else "VL$playlistId"
        val v = api.call("browse", body().put("browseId", browseId))
        val header = Parse.findFirst(v, "musicResponsiveHeaderRenderer") ?: Parse.findFirst(v, "musicDetailHeaderRenderer") ?: Parse.findFirst(v, "musicHeaderRenderer") ?: JSONObject()
        val title = header.obj("title").text() ?: if (browseId == "VLLM" || browseId == "FEmusic_liked_videos") "Liked music" else ""
        val author = header.obj("straplineTextOne").text()
        val sub = header.obj("secondSubtitle").text() ?: header.obj("subtitle").text()
        val th = Parse.thumbs(header.optJSONObject("thumbnail"))
        val rows = Parse.findAll(v.optJSONObject("contents"), "musicResponsiveListItemRenderer", skip = setOf("musicCarouselShelfRenderer"))
        val tracks = rows.mapNotNull { Parse.responsive(it)?.track }
        val editable = Parse.findFirst(v, "musicEditablePlaylistDetailHeaderRenderer") != null
        return PlaylistPage(playlistId.removePrefix("VL"), title, author, sub, th, tracks, Parse.continuationToken(v.optJSONObject("contents")), editable)
    }

    suspend fun playlistMore(token: String): Pair<List<Track>, String?> {
        val v = api.call("browse", body().put("continuation", token))
        val rows = Parse.findAll(v, "musicResponsiveListItemRenderer")
        return rows.mapNotNull { Parse.responsive(it)?.track } to Parse.continuationToken(v)
    }

    // ---- playing ----

    /** The queue that plays from a song, an album's playlist or a radio. */
    suspend fun next(videoId: String?, playlistId: String? = null, params: String? = null, continuation: String? = null): WatchNext {
        val b = body()
        if (continuation != null) b.put("continuation", continuation)
        if (videoId != null) b.put("videoId", videoId)
        if (playlistId != null) b.put("playlistId", playlistId)
        if (params != null) b.put("params", params)
        b.put("isAudioOnly", true).put("enablePersistentPlaylistPanel", true).put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
        val v = api.call("next", b)
        val panel = Parse.findFirst(v, "playlistPanelRenderer") ?: Parse.findFirst(v, "playlistPanelContinuation")
        val tracks = panel?.optJSONArray("contents").objects().mapNotNull { c ->
            (c.optJSONObject("playlistPanelVideoRenderer") ?: c.optJSONObject("playlistPanelVideoWrapperRenderer"))?.let(Parse::panelVideo)
        }
        val tabs = v.arr("contents.singleColumnMusicWatchNextResultsRenderer.tabbedRenderer.watchNextTabbedResultsRenderer.tabs").objects()
        fun tabBrowse(prefix: String) = tabs.firstNotNullOfOrNull { it.str("tabRenderer.endpoint.browseEndpoint.browseId")?.takeIf { id -> id.startsWith(prefix) } }
        return WatchNext(tracks, Parse.continuationToken(panel?.optJSONArray("continuations")), tabBrowse("MPLY"), tabBrowse("MPTRt"), panel?.optStringOrNull("playlistId"),
            if (account.session() != null) Parse.findString(v, "likeStatus")?.let { it == "LIKE" } else null)
    }

    /** Radio from a song: YouTube Music's "Start radio". */
    suspend fun radio(videoId: String) = next(videoId, "RDAMVM$videoId")

    suspend fun related(browseId: String): List<Shelf> {
        val v = api.call("browse", body().put("browseId", browseId))
        return Parse.shelves(v.arr("contents.sectionListRenderer.contents"))
    }

    // ---- lyrics ----

    /** Synced lyrics from LRCLIB when it has them, else YouTube Music's own (unsynced). */
    suspend fun lyrics(track: Track, lyricsBrowseId: String?): Lyrics? {
        runCatching { lrclib(track) }.getOrNull()?.let { return it }
        if (lyricsBrowseId != null) {
            runCatching {
                val v = api.call("browse", body().put("browseId", lyricsBrowseId))
                val shelf = Parse.findFirst(v, "musicDescriptionShelfRenderer")
                val text = shelf?.obj("description").text()
                if (text != null) {
                    val source = shelf!!.obj("footer").text() ?: "YouTube Music"
                    return Lyrics(text.lines().map { LyricLine(null, it) }, source)
                }
            }
        }
        return null
    }

    private suspend fun lrclib(track: Track): Lyrics? {
        val artist = track.artists.firstOrNull()?.name ?: return null
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        var url = "https://lrclib.net/api/get?track_name=${enc(track.title)}&artist_name=${enc(artist)}"
        track.album?.name?.let { url += "&album_name=${enc(it)}" }
        track.duration?.let { url += "&duration=$it" }
        val hit = runCatching { JSONObject(api.getText(url)) }.getOrNull()
            ?: runCatching {
                val arr = JSONArray(api.getText("https://lrclib.net/api/search?track_name=${enc(track.title)}&artist_name=${enc(artist)}"))
                arr.objects().filter { it.optStringOrNull("syncedLyrics") != null }.minByOrNull { kotlin.math.abs(it.optDouble("duration", 0.0) - (track.duration ?: 0)) }
            }.getOrNull()
            ?: return null
        hit.optStringOrNull("syncedLyrics")?.let { lrc -> parseLrc(lrc).takeIf { it.isNotEmpty() }?.let { return Lyrics(it, "LRCLIB") } }
        return hit.optStringOrNull("plainLyrics")?.let { p -> Lyrics(p.lines().map { LyricLine(null, it) }, "LRCLIB") }
    }

    // ---- library (signed in) ----

    suspend fun libraryPlaylists(): List<Item> = libraryGrid("FEmusic_liked_playlists")
    suspend fun libraryAlbums(): List<Item> = libraryGrid("FEmusic_liked_albums")
    suspend fun libraryArtists(): List<Item> = libraryGrid("FEmusic_library_corpus_artists")
    suspend fun history(): List<Track> {
        val v = api.callSignedIn("browse", body().put("browseId", "FEmusic_history"))
        return Parse.findAll(v, "musicResponsiveListItemRenderer").mapNotNull { Parse.responsive(it)?.track }
    }

    private suspend fun libraryGrid(id: String): List<Item> {
        val v = api.callSignedIn("browse", body().put("browseId", id))
        val two = Parse.findAll(v, "musicTwoRowItemRenderer").mapNotNull(Parse::twoRow)
        val rows = Parse.findAll(v, "musicResponsiveListItemRenderer").mapNotNull { Parse.responsive(it) }
        return (two + rows).filter { it.kind != ItemKind.Song || it.browseId != null }.distinctBy { it.browseId ?: it.title }
    }

    suspend fun like(videoId: String, on: Boolean) {
        api.callSignedIn(if (on) "like/like" else "like/removelike", body().put("target", JSONObject().put("videoId", videoId)))
    }

    /** Whether the signed-in account likes [videoId], from the player's next response. */
    suspend fun isLiked(videoId: String): Boolean? {
        if (account.session() == null) return null
        val v = api.call("next", body().put("videoId", videoId).put("isAudioOnly", true))
        val status = Parse.findString(v, "likeStatus") ?: return null
        return status == "LIKE"
    }

    suspend fun addToPlaylist(playlistId: String, videoId: String) {
        val action = JSONObject().put("action", "ACTION_ADD_VIDEO").put("addedVideoId", videoId).put("dedupeOption", "DEDUPE_OPTION_SKIP")
        api.callSignedIn("browse/edit_playlist", body().put("playlistId", playlistId.removePrefix("VL")).put("actions", JSONArray().put(action)))
    }

    suspend fun createPlaylist(title: String, videoIds: List<String> = emptyList()): String? {
        val b = body().put("title", title).put("privacyStatus", "PRIVATE")
        if (videoIds.isNotEmpty()) b.put("videoIds", JSONArray(videoIds))
        return api.callSignedIn("playlist/create", b).optStringOrNull("playlistId")
    }

    suspend fun subscribe(channelId: String, on: Boolean) {
        api.callSignedIn(if (on) "subscription/subscribe" else "subscription/unsubscribe", body().put("channelIds", JSONArray().put(channelId)))
    }

    suspend fun accountProfile(): Account.Profile? {
        val v = api.callSignedIn("account/account_menu", body())
        val h = Parse.findFirst(v, "activeAccountHeaderRenderer") ?: return null
        return Account.Profile(h.obj("accountName").text() ?: return null, h.obj("channelHandle").text(), Parse.thumbs(h.optJSONObject("accountPhoto")).lastOrNull()?.url)
    }

    // ---- links ----

    /** A playlist or album link's queue, or a single song. */
    data class Opened(val track: Track? = null, val playlistId: String? = null, val browseId: String? = null)

    fun parseLink(text: String): Opened? {
        val url = Regex("https?://\\S+").find(text)?.value ?: return null
        val uri = android.net.Uri.parse(url)
        val host = uri.host ?: return null
        val list = uri.getQueryParameter("list")
        val v = when {
            host == "youtu.be" -> uri.pathSegments.firstOrNull()
            else -> uri.getQueryParameter("v")
        }
        if (v != null && rs.ytm.mobile.data.isVideoId(v)) return Opened(track = Track(v, ""), playlistId = list)
        if (list != null) return Opened(playlistId = list)
        val segs = uri.pathSegments
        if (segs.size >= 2 && (segs[0] == "browse" || segs[0] == "channel")) return Opened(browseId = segs[1])
        return null
    }
}

/** `[mm:ss.xx] line` LRC text into timed lines (several stamps on one line each count). */
fun parseLrc(lrc: String): List<LyricLine> {
    val re = Regex("\\[(\\d+):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    val out = mutableListOf<LyricLine>()
    for (line in lrc.lines()) {
        val stamps = re.findAll(line).toList()
        if (stamps.isEmpty()) continue
        val text = line.substring(stamps.last().range.last + 1).trim()
        for (m in stamps) {
            val min = m.groupValues[1].toLong()
            val sec = m.groupValues[2].toLong()
            val frac = m.groupValues[3]
            val ms = when (frac.length) { 0 -> 0L; 1 -> frac.toLong() * 100; 2 -> frac.toLong() * 10; else -> frac.take(3).toLong() }
            out.add(LyricLine(min * 60_000 + sec * 1000 + ms, text))
        }
    }
    return out.sortedBy { it.startMs }
}

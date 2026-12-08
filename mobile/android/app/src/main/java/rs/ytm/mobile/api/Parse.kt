package rs.ytm.mobile.api

import org.json.JSONArray
import org.json.JSONObject
import rs.ytm.mobile.data.Item
import rs.ytm.mobile.data.ItemKind
import rs.ytm.mobile.data.Link
import rs.ytm.mobile.data.Shelf
import rs.ytm.mobile.data.Thumb
import rs.ytm.mobile.data.Track
import rs.ytm.mobile.data.arr
import rs.ytm.mobile.data.isVideoId
import rs.ytm.mobile.data.obj
import rs.ytm.mobile.data.objects
import rs.ytm.mobile.data.optStringOrNull
import rs.ytm.mobile.data.str
import rs.ytm.mobile.data.text

/**
 * Reading YouTube Music's WEB_REMIX responses: the renderers desktop ytm-rs reads in
 * `ytm.rs`, in the same spirit (lenient, skipping what doesn't parse).
 */
object Parse {
    /** Every object under [key], anywhere below [v], not descending into [skip] keys. */
    fun findAll(v: Any?, key: String, skip: Set<String> = emptySet(), out: MutableList<JSONObject> = mutableListOf()): MutableList<JSONObject> {
        when (v) {
            is JSONObject -> {
                val it = v.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    if (k in skip) continue
                    val child = v.opt(k)
                    if (k == key && child is JSONObject) out.add(child) else findAll(child, key, skip, out)
                }
            }
            is JSONArray -> for (i in 0 until v.length()) findAll(v.opt(i), key, skip, out)
        }
        return out
    }

    fun findFirst(v: Any?, key: String): JSONObject? = findAll(v, key).firstOrNull()

    /** The first string value of [key] anywhere below [v]. */
    fun findString(v: Any?, key: String): String? {
        when (v) {
            is JSONObject -> {
                val it = v.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    val child = v.opt(k)
                    if (k == key && child is String) return child
                    findString(child, key)?.let { s -> return s }
                }
            }
            is JSONArray -> for (i in 0 until v.length()) findString(v.opt(i), key)?.let { return it }
        }
        return null
    }

    fun thumbs(o: JSONObject?): List<Thumb> {
        if (o == null) return emptyList()
        val list = o.arr("musicThumbnailRenderer.thumbnail.thumbnails")
            ?: o.arr("thumbnail.thumbnails")
            ?: o.arr("thumbnails")
            ?: o.arr("croppedSquareThumbnailRenderer.thumbnail.thumbnails")
            ?: findFirst(o, "thumbnail")?.optJSONArray("thumbnails")
        return list.objects().map { Thumb.fromJson(it) }.filter { it.url.startsWith("https://") }
    }

    private fun pageType(ep: JSONObject?): String? = ep?.str("browseEndpoint.browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType")

    private fun kindOfPage(t: String?, subtitle: String = ""): ItemKind? = when (t) {
        "MUSIC_PAGE_TYPE_ALBUM", "MUSIC_PAGE_TYPE_AUDIOBOOK" -> when {
            subtitle.startsWith("Single") -> ItemKind.Single
            subtitle.startsWith("EP") -> ItemKind.Ep
            else -> ItemKind.Album
        }
        "MUSIC_PAGE_TYPE_ARTIST", "MUSIC_PAGE_TYPE_USER_CHANNEL", "MUSIC_PAGE_TYPE_LIBRARY_ARTIST" -> ItemKind.Artist
        "MUSIC_PAGE_TYPE_PLAYLIST" -> ItemKind.Playlist
        "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE" -> ItemKind.Podcast
        "MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE" -> ItemKind.Episode
        else -> null
    }

    private fun videoType(watch: JSONObject?): String? = watch?.str("watchEndpointMusicSupportedConfigs.watchEndpointMusicConfig.musicVideoType")

    private fun explicit(o: JSONObject): Boolean = o.optJSONArray("badges").objects().any { it.str("musicInlineBadgeRenderer.icon.iconType") == "MUSIC_EXPLICIT_BADGE" } ||
        o.optJSONArray("subtitleBadges").objects().any { it.str("musicInlineBadgeRenderer.icon.iconType") == "MUSIC_EXPLICIT_BADGE" }

    private val durationRe = Regex("^(\\d+:)?\\d{1,2}:\\d{2}$")

    fun parseDuration(s: String?): Int? {
        if (s == null || !durationRe.matches(s.trim())) return null
        return s.trim().split(':').fold(0) { acc, p -> acc * 60 + (p.toIntOrNull() ?: 0) }
    }

    fun parsePlays(s: String?): Long? {
        val m = Regex("([\\d.,]+)\\s*([KMB]?)\\s+(plays|views)", RegexOption.IGNORE_CASE).find(s ?: return null) ?: return null
        val n = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val mul = when (m.groupValues[2].uppercase()) { "K" -> 1e3; "M" -> 1e6; "B" -> 1e9; else -> 1.0 }
        return (n * mul).toLong()
    }

    /** Artist and album links out of a byline's runs. */
    private fun bylineLinks(runs: List<JSONObject>): Pair<List<Link>, Link?> {
        val artists = mutableListOf<Link>()
        var album: Link? = null
        for (r in runs) {
            val t = r.optString("text")
            val ep = r.optJSONObject("navigationEndpoint")
            when (kindOfPage(pageType(ep))) {
                ItemKind.Artist -> artists.add(Link(t, ep?.str("browseEndpoint.browseId")))
                ItemKind.Album, ItemKind.Single, ItemKind.Ep -> album = Link(t, ep?.str("browseEndpoint.browseId"))
                else -> {}
            }
        }
        if (artists.isEmpty()) {
            // Plain text artists ("Song • Artist • Album"): the first run that isn't a separator or a type.
            val plain = runs.map { it.optString("text") }.filter { it.isNotBlank() && it.trim() != "•" && it.trim() != "&" && it.trim() != "," }
            val skipWords = setOf("Song", "Video", "Episode", "Single", "EP", "Album", "Playlist", "Artist", "Podcast")
            plain.firstOrNull { it !in skipWords && parseDuration(it) == null && parsePlays(it) == null && !it.matches(Regex("\\d{4}")) }?.let { artists.add(Link(it)) }
        }
        return artists to album
    }

    // ---- items ----

    fun twoRow(o: JSONObject): Item? {
        val title = o.obj("title").text() ?: return null
        val subtitleRuns = o.obj("subtitle")?.optJSONArray("runs").objects()
        val subtitle = subtitleRuns.joinToString("") { it.optString("text") }
        val ep = o.optJSONObject("navigationEndpoint")
        val th = thumbs(o.optJSONObject("thumbnailRenderer"))
        val watch = ep?.optJSONObject("watchEndpoint")
        if (watch != null && isVideoId(watch.optString("videoId"))) {
            val (artists, album) = bylineLinks(subtitleRuns)
            val vt = videoType(watch)
            val track = Track(
                id = watch.optString("videoId"), title = title, artists = artists, album = album, thumbs = th,
                video = vt != null && vt != "MUSIC_VIDEO_TYPE_ATV", musicVideo = vt == "MUSIC_VIDEO_TYPE_OMV", explicit = explicit(o),
            )
            return Item(if (track.video) ItemKind.Video else ItemKind.Song, title, subtitle, th, track = track)
        }
        val browseId = ep?.str("browseEndpoint.browseId") ?: return null
        val kind = kindOfPage(pageType(ep), subtitle) ?: if (browseId.startsWith("MPRE")) ItemKind.Album else if (browseId.startsWith("UC")) ItemKind.Artist else ItemKind.Playlist
        val playlistId = findString(o.optJSONObject("thumbnailOverlay"), "playlistId")
            ?: if (browseId.startsWith("VL")) browseId.removePrefix("VL") else null
        return Item(kind, title, subtitle, th, browseId = browseId, playlistId = playlistId)
    }

    /** A list row: a song or video, or an album/artist/playlist in search results and the library. */
    fun responsive(o: JSONObject, fallbackArtists: List<Link> = emptyList(), fallbackAlbum: Link? = null, fallbackThumbs: List<Thumb> = emptyList()): Item? {
        val cols = o.optJSONArray("flexColumns").objects().map { it.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text") }
        val titleRuns = cols.getOrNull(0)?.optJSONArray("runs").objects()
        val title = titleRuns.joinToString("") { it.optString("text") }.ifEmpty { return null }
        val rest = cols.drop(1).flatMap { it?.optJSONArray("runs").objects() }
        val subtitle = cols.drop(1).map { c -> c?.optJSONArray("runs").objects().joinToString("") { it.optString("text") } }.filter { it.isNotBlank() }.joinToString(" • ")
        val th = thumbs(o.optJSONObject("thumbnail")).ifEmpty { fallbackThumbs }
        val rowEp = o.optJSONObject("navigationEndpoint")
        val videoId = o.str("playlistItemData.videoId")
            ?: titleRuns.firstNotNullOfOrNull { it.str("navigationEndpoint.watchEndpoint.videoId") }
            ?: findString(o.optJSONObject("overlay"), "videoId")
            ?: rowEp?.str("watchEndpoint.videoId")
        val rowPage = pageType(rowEp)
        if (videoId != null && isVideoId(videoId) && (rowPage == null || rowPage == "MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE")) {
            val watch = titleRuns.firstNotNullOfOrNull { it.str("navigationEndpoint.watchEndpoint.videoId")?.let { _ -> it.obj("navigationEndpoint.watchEndpoint") } }
                ?: findFirst(o.optJSONObject("overlay"), "watchEndpoint")
            val vt = videoType(watch)
            val (artists0, album0) = bylineLinks(rest)
            val fixed = o.optJSONArray("fixedColumns").objects().firstNotNullOfOrNull { it.obj("musicResponsiveListItemFixedColumnRenderer.text").text() }
            val duration = parseDuration(fixed) ?: rest.firstNotNullOfOrNull { parseDuration(it.optString("text")) }
            val isVideo = (vt != null && vt != "MUSIC_VIDEO_TYPE_ATV") || rest.firstOrNull()?.optString("text") == "Video"
            val track = Track(
                id = videoId, title = title,
                artists = artists0.ifEmpty { fallbackArtists }, album = album0 ?: fallbackAlbum,
                duration = duration, thumbs = th,
                trackNr = o.obj("index").text()?.toIntOrNull(),
                plays = rest.firstNotNullOfOrNull { parsePlays(it.optString("text")) },
                video = isVideo, musicVideo = vt == "MUSIC_VIDEO_TYPE_OMV", explicit = explicit(o),
            )
            val kind = if (rowPage == "MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE" || vt == "MUSIC_VIDEO_TYPE_PODCAST_EPISODE") ItemKind.Episode else if (isVideo) ItemKind.Video else ItemKind.Song
            return Item(kind, title, subtitle, th, track = track)
        }
        val browseId = rowEp?.str("browseEndpoint.browseId") ?: return null
        val kind = kindOfPage(rowPage, subtitle) ?: return null
        val playlistId = findString(o.optJSONObject("overlay"), "playlistId") ?: if (browseId.startsWith("VL")) browseId.removePrefix("VL") else null
        return Item(kind, title, subtitle, th, browseId = browseId, playlistId = playlistId)
    }

    fun panelVideo(o0: JSONObject): Track? {
        val o = o0.obj("primaryRenderer.playlistPanelVideoRenderer") ?: o0
        val id = o.optStringOrNull("videoId") ?: return null
        if (!isVideoId(id)) return null
        val runs = o.obj("longBylineText")?.optJSONArray("runs").objects()
        val (artists, album) = bylineLinks(runs)
        val vt = videoType(o.obj("navigationEndpoint.watchEndpoint"))
        return Track(
            id = id,
            title = o.obj("title").text() ?: return null,
            artists = artists,
            album = album,
            duration = parseDuration(o.obj("lengthText").text()),
            thumbs = thumbs(o),
            video = vt != null && vt != "MUSIC_VIDEO_TYPE_ATV",
            musicVideo = vt == "MUSIC_VIDEO_TYPE_OMV",
            explicit = explicit(o),
        )
    }

    private fun navButton(o: JSONObject): Item? {
        val title = o.obj("buttonText").text() ?: return null
        val ep = o.obj("clickCommand.browseEndpoint") ?: return null
        return Item(ItemKind.Playlist, title, "", emptyList(), browseId = ep.optString("browseId"), params = ep.optStringOrNull("params"))
    }

    private fun contentItem(c: JSONObject, fallbackArtists: List<Link> = emptyList(), fallbackAlbum: Link? = null, fallbackThumbs: List<Thumb> = emptyList()): Item? =
        c.optJSONObject("musicTwoRowItemRenderer")?.let(::twoRow)
            ?: c.optJSONObject("musicResponsiveListItemRenderer")?.let { responsive(it, fallbackArtists, fallbackAlbum, fallbackThumbs) }
            ?: c.optJSONObject("musicMultiRowListItemRenderer")?.let(::multiRow)
            ?: c.optJSONObject("musicNavigationButtonRenderer")?.let(::navButton)

    private fun multiRow(o: JSONObject): Item? {
        val title = o.obj("title").text() ?: return null
        val ep = o.obj("onTap.watchEndpoint") ?: findFirst(o, "watchEndpoint")
        val id = ep?.optStringOrNull("videoId") ?: return null
        val sub = o.obj("subtitle").text() ?: ""
        val th = thumbs(o.optJSONObject("thumbnail"))
        return Item(ItemKind.Episode, title, sub, th, track = Track(id, title, listOfNotNull(o.obj("subtitle")?.optJSONArray("runs").objects().lastOrNull()?.let { Link(it.optString("text")) }), thumbs = th))
    }

    /** The shelves of a section list (home, explore, artist pages, search). */
    fun shelves(contents: JSONArray?): List<Shelf> {
        val out = mutableListOf<Shelf>()
        // Search answers with one itemSectionRenderer per row (Dec 2026): one list of them.
        val loose = mutableListOf<Item>()
        fun flush() {
            if (loose.isNotEmpty()) out.add(Shelf("", loose.toList()))
            loose.clear()
        }
        for (c in contents.objects()) {
            val section = c.optJSONObject("itemSectionRenderer")
            if (section != null) {
                section.optJSONArray("contents").objects().mapNotNullTo(loose) { contentItem(it) }
                continue
            }
            flush()
            shelf(c)?.let(out::add)
        }
        flush()
        return out
    }

    fun shelf(s: JSONObject): Shelf? {
        s.optJSONObject("musicCarouselShelfRenderer")?.let { c ->
            val h = c.obj("header.musicCarouselShelfBasicHeaderRenderer")
            val more = h?.obj("moreContentButton.buttonRenderer.navigationEndpoint.browseEndpoint") ?: h?.obj("title.runs.0.navigationEndpoint.browseEndpoint")
            val items = c.optJSONArray("contents").objects().mapNotNull { contentItem(it) }
            if (items.isEmpty()) return null
            return Shelf(h?.obj("title").text() ?: "", items, h?.obj("strapline").text(), more?.optStringOrNull("browseId"), more?.optStringOrNull("params"))
        }
        s.optJSONObject("musicImmersiveCarouselShelfRenderer")?.let { c ->
            val items = c.optJSONArray("contents").objects().mapNotNull { contentItem(it) }
            if (items.isEmpty()) return null
            return Shelf(c.obj("header.musicCarouselShelfBasicHeaderRenderer.title").text() ?: "", items)
        }
        s.optJSONObject("musicShelfRenderer")?.let { c ->
            val items = c.optJSONArray("contents").objects().mapNotNull { contentItem(it) }
            if (items.isEmpty()) return null
            val more = c.obj("bottomEndpoint.browseEndpoint") ?: c.obj("title.runs.0.navigationEndpoint.browseEndpoint")
            return Shelf(c.obj("title").text() ?: "", items, null, more?.optStringOrNull("browseId"), more?.optStringOrNull("params"))
        }
        s.optJSONObject("gridRenderer")?.let { g ->
            val items = g.optJSONArray("items").objects().mapNotNull { contentItem(it) }
            if (items.isEmpty()) return null
            return Shelf(g.obj("header.gridHeaderRenderer.title").text() ?: "", items)
        }
        s.optJSONObject("musicPlaylistShelfRenderer")?.let { c ->
            val items = c.optJSONArray("contents").objects().mapNotNull { contentItem(it) }
            if (items.isEmpty()) return null
            return Shelf("", items)
        }
        return null
    }

    /** Search's top result card. */
    fun cardShelf(o: JSONObject): Item? {
        val title = o.obj("title").text() ?: return null
        val sub = o.obj("subtitle")?.optJSONArray("runs").objects()
        val subtitle = sub.joinToString("") { it.optString("text") }
        val th = thumbs(o.optJSONObject("thumbnail"))
        val ep = o.obj("title.runs.0.navigationEndpoint") ?: o.optJSONObject("onTap")
        val watch = ep?.optJSONObject("watchEndpoint")
        if (watch != null && isVideoId(watch.optString("videoId"))) {
            val (artists, album) = bylineLinks(sub)
            val vt = videoType(watch)
            val t = Track(watch.optString("videoId"), title, artists, album, sub.firstNotNullOfOrNull { parseDuration(it.optString("text")) }, th, video = vt != null && vt != "MUSIC_VIDEO_TYPE_ATV")
            return Item(if (t.video) ItemKind.Video else ItemKind.Song, title, subtitle, th, track = t)
        }
        val browseId = ep?.str("browseEndpoint.browseId") ?: return null
        val kind = kindOfPage(pageType(ep), subtitle) ?: ItemKind.Artist
        return Item(kind, title, subtitle, th, browseId = browseId)
    }

    fun continuationToken(v: Any?): String? =
        findString(findFirst(v, "nextContinuationData"), "continuation")
            ?: findString(findFirst(v, "nextRadioContinuationData"), "continuation")
            ?: findString(findFirst(v, "continuationCommand"), "token")
}

package rs.ytm.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import rs.ytm.mobile.api.SearchFilter
import rs.ytm.mobile.data.HomeFeed
import rs.ytm.mobile.data.Item
import rs.ytm.mobile.data.SearchResults
import rs.ytm.mobile.data.Shelf
import rs.ytm.mobile.data.Track

@Composable
fun TopBar(title: String, back: Boolean = true, actions: @Composable () -> Unit = {}) {
    val nav = LocalNav.current
    Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back) IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } else Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        actions()
    }
}

/** Space under lists for the mini player and the tab bar. */
val BottomSpace = 150.dp

// ---- Home ----

@Composable
fun HomeScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    var chip by rememberSaveable { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableStateOf(0) }
    val signedIn by app.account.signedIn.collectAsState()
    val (load, retry) = rememberLoad(chip, refreshKey, signedIn?.cookie?.length) { app.music.home(chip) }
    val more = remember(load) { mutableStateListOf<Shelf>() }
    var token by remember(load) { mutableStateOf((load as? Load.Ready<HomeFeed>)?.value?.continuation) }
    val list = rememberLazyListState()
    val atEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 3 } ?: false } }
    LaunchedEffect(atEnd, token) {
        val t = token ?: return@LaunchedEffect
        if (!atEnd) return@LaunchedEffect
        token = null
        runCatching { app.music.homeMore(t) }.onSuccess { (s, next) -> more.addAll(s); token = next }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("ytm-rs", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
            IconButton(onClick = { nav.select(Tab.Search) }) { Icon(Icons.Default.Search, "Search") }
            IconButton(onClick = { nav.open(Screen.Settings) }) { Icon(Icons.Default.Settings, "Settings") }
        }
        PullToRefreshBox(isRefreshing = false, onRefresh = { refreshKey++ }) {
            LoadView(load, retry) { feed ->
                LazyColumn(state = list, contentPadding = PaddingValues(bottom = BottomSpace)) {
                    if (feed.chips.isNotEmpty() || chip != null) item {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(feed.chips) { (label, params) ->
                                FilterChip(selected = chip == params, onClick = { chip = if (chip == params) null else params }, label = { Text(label) })
                            }
                        }
                    }
                    items(feed.shelves + more) { ShelfView(it) }
                }
            }
        }
    }
}

// ---- Explore ----

@Composable
fun ExploreScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val (load, retry) = rememberLoad("explore") { app.music.explore() to runCatching { app.music.moods() }.getOrDefault(emptyList()) }
    Column(Modifier.fillMaxSize()) {
        TopBar("Explore", back = false)
        LoadView(load, retry) { (shelves, moods) ->
            LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
                item {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        QuickTile("New releases", Modifier.weight(1f)) { nav.open(Screen.Browse("FEmusic_new_releases", null, "New releases")) }
                        QuickTile("Charts", Modifier.weight(1f)) { nav.open(Screen.Browse("FEmusic_charts", null, "Charts")) }
                    }
                }
                items(shelves.filter { s -> s.items.none { it.params != null } }) { ShelfView(it) }
                moods.forEach { group ->
                    item { ShelfHeader(group.title.ifEmpty { "Moods & genres" }) }
                    item { MoodGrid(group.items) }
                }
            }
        }
    }
}

@Composable
private fun QuickTile(label: String, modifier: Modifier, onClick: () -> Unit) {
    val accent = LocalAccent.current
    Box(
        modifier.height(64.dp).clip(RoundedCornerShape(10.dp)).background(Brush.linearGradient(listOf(accent.copy(alpha = 0.45f), Surface2))).clickable(onClick = onClick).padding(14.dp),
        contentAlignment = Alignment.BottomStart,
    ) { Text(label, style = MaterialTheme.typography.titleMedium) }
}

private val moodColors = listOf(0xFF7C3AED, 0xFFDB2777, 0xFF0891B2, 0xFF65A30D, 0xFFEA580C, 0xFF2563EB, 0xFFCA8A04, 0xFF059669).map { Color(it) }

@Composable
private fun MoodGrid(items: List<Item>) {
    val open = rememberOpen()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(2).forEachIndexed { r, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEachIndexed { c, item ->
                    val col = moodColors[(r * 2 + c + item.title.length) % moodColors.size]
                    Row(
                        Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(8.dp)).background(Surface2).clickable { open(item) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(6.dp).fillMaxHeightCompat().background(col))
                        Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp), fontWeight = FontWeight.Medium)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private fun Modifier.fillMaxHeightCompat() = this.then(Modifier.height(48.dp))

// ---- Search ----

@Composable
fun SearchScreen() {
    val app = LocalApp.current
    var text by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf(SearchFilter.All) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var recent by remember { mutableStateOf(app.settings.recentSearches) }
    val focus = remember { FocusRequester() }
    val fm = LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(text) {
        if (query == text) return@LaunchedEffect
        delay(200)
        suggestions = runCatching { app.music.suggestions(text) }.getOrDefault(emptyList())
    }
    LaunchedEffect(Unit) { if (query == null) focus.requestFocus() }
    fun submit(q: String) {
        if (q.isBlank()) return
        text = q
        query = q
        keyboard?.hide()
        fm.clearFocus()
        recent = (listOf(q) + recent.filter { it != q }).take(12)
        app.settings.recentSearches = recent
    }
    Column(Modifier.fillMaxSize()) {
        TextField(
            value = text,
            onValueChange = { text = it; if (it.isEmpty()) query = null },
            placeholder = { Text("Songs, albums, artists, playlists") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = { if (text.isNotEmpty()) IconButton(onClick = { text = ""; query = null; focus.requestFocus() }) { Icon(Icons.Default.Close, "Clear") } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit(text) }),
            shape = RoundedCornerShape(28.dp),
            colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, focusedContainerColor = Surface2, unfocusedContainerColor = Surface2),
            modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(focus),
        )
        val q = query
        if (q == null || q != text) {
            val rows = if (text.isBlank()) recent.map { it to true } else suggestions.map { it to false }
            LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
                if (text.isBlank() && recent.isNotEmpty()) item { ShelfHeader("Recent searches") }
                items(rows) { (s, isRecent) ->
                    Row(Modifier.fillMaxWidth().clickable { submit(s) }.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (isRecent) Icons.Default.History else Icons.Default.Search, null, tint = Muted)
                        Spacer(Modifier.width(16.dp))
                        Text(s, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Default.NorthWest, "Use", tint = Muted, modifier = Modifier.size(18.dp).clickable { text = s })
                    }
                }
            }
        } else {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SearchFilter.entries) { f -> FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) }) }
            }
            LaunchedEffect(q) { keyboard?.hide() }
            val (load, retry) = rememberLoad(q, filter) { app.music.search(q, filter) }
            LoadView(load, retry) { r -> SearchResultsView(r) }
        }
    }
}

@Composable
private fun SearchResultsView(r: SearchResults) {
    val open = rememberOpen()
    val app = LocalApp.current
    val cur by app.hub.queue.collectAsState()
    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
        r.top?.let { top ->
            item {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(12.dp)).background(Surface1).clickable { open(top) }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(top.thumbs, Modifier.size(84.dp), size = 240, circle = top.kind == rs.ytm.mobile.data.ItemKind.Artist)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("TOP RESULT", style = MaterialTheme.typography.labelSmall, color = LocalAccent.current)
                        Text(top.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(top.subtitle, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (top.track != null) IconButton(onClick = { app.hub.playRadio(top.track) }) { Icon(Icons.Default.Radio, "Radio") }
                }
            }
        }
        r.shelves.forEach { shelf ->
            if (shelf.title.isNotEmpty()) item { ShelfHeader(shelf.title) }
            items(shelf.items) { item -> ResultRow(item, cur.current?.id) { open(item) } }
        }
    }
}

@Composable
fun ResultRow(item: Item, playingId: String?, onClick: () -> Unit) {
    if (item.track != null) {
        TrackRow(item.track, playing = playingId == item.track.id, subtitle = item.subtitle.ifEmpty { null }, onClick = onClick)
        return
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Artwork(item.thumbs, Modifier.size(52.dp), size = 120, round = 4.dp, circle = item.kind == rs.ytm.mobile.data.ItemKind.Artist)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(item.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

// ---- Album ----

@Composable
fun AlbumScreen(browseId: String) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val (load, retry) = rememberLoad(browseId) { app.music.album(browseId) }
    val cur by app.hub.queue.collectAsState()
    Column(Modifier.fillMaxSize()) {
        TopBar("")
        LoadView(load, retry) { a ->
            LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
                item { Hero(a.thumbs, a.title, listOfNotNull(a.kind, a.artists.joinToString(", ") { it.name }.ifEmpty { null }, a.year).joinToString(" • "), onSubtitle = a.artists.firstOrNull { it.id != null }?.let { ar -> { nav.open(Screen.Artist(ar.id!!)) } }) }
                item {
                    PlayButtons(
                        onPlay = { if (a.playlistId != null) app.hub.playPlaylist(a.playlistId) else app.hub.play(a.tracks) },
                        onShuffle = { if (a.playlistId != null) app.hub.playPlaylist(a.playlistId, shuffle = true) else app.hub.play(a.tracks.shuffled()) },
                    )
                }
                a.description?.let { d -> item { Text(d, color = Muted, maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) } }
                itemsIndexed(a.tracks) { i, t ->
                    TrackRow(t, index = t.trackNr ?: (i + 1), showArt = false, playing = cur.current?.id == t.id) {
                        if (a.playlistId != null) app.hub.playPlaylist(a.playlistId, startVideoId = t.id) else app.hub.play(a.tracks, i)
                    }
                }
                item {
                    val total = a.tracks.sumOf { it.duration ?: 0 }
                    Text("${a.tracks.size} songs • ${fmtSecs(total)}", color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
                }
                items(a.other) { ShelfView(it) }
            }
        }
    }
}

@Composable
fun Hero(thumbs: List<rs.ytm.mobile.data.Thumb>, title: String, subtitle: String, circle: Boolean = false, onSubtitle: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Artwork(thumbs, Modifier.fillMaxWidth(0.66f).aspectRatio(1f), size = 720, round = 10.dp, circle = circle)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotEmpty()) Text(subtitle, color = Muted, modifier = if (onSubtitle != null) Modifier.clickable(onClick = onSubtitle) else Modifier, maxLines = 2)
    }
}

// ---- Artist ----

@Composable
fun ArtistScreen(browseId: String) {
    val app = LocalApp.current
    val (load, retry) = rememberLoad(browseId) { app.music.artist(browseId) }
    val cur by app.hub.queue.collectAsState()
    val scope = rememberCoroutineScope()
    LoadView(load, retry) { a ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomSpace)) {
            item {
                Box(Modifier.fillMaxWidth().aspectRatio(1.1f)) {
                    Artwork(a.thumbs, Modifier.fillMaxSize(), size = 1080, round = 0.dp)
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.4f), Color.Transparent, Background))))
                    Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                        Text(a.name, style = MaterialTheme.typography.headlineLarge)
                        a.subscribers?.let { Text("$it subscribers", color = Muted) }
                    }
                    Box(Modifier.statusBarsPadding()) { TopBar("") }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    a.shufflePlaylist?.let { OutlinedButton(onClick = { app.hub.playPlaylist(it, shuffle = true) }) { Text("Shuffle") } }
                    a.radioPlaylist?.let { OutlinedButton(onClick = { app.hub.playPlaylist(it) }) { Text("Radio") } }
                    if (app.account.session() != null && browseId.startsWith("UC")) OutlinedButton(onClick = {
                        scope.launch { runCatching { app.music.subscribe(browseId, true) }.onSuccess { app.hub.say("Subscribed to ${a.name}") }.onFailure { app.hub.say("Couldn't subscribe") } }
                    }) { Text("Subscribe") }
                }
            }
            a.shelves.forEach { shelf ->
                if (shelf.isSongList) {
                    item { ShelfHeader(shelf.title, onMore = shelf.moreBrowseId?.let { id -> { app.hub.playPlaylist(id.removePrefix("VL")) } }) }
                    items(shelf.items.take(5)) { item -> TrackRow(item.track!!, playing = cur.current?.id == item.track.id) { app.hub.play(shelf.items.mapNotNull { it.track }, shelf.items.indexOf(item)) } }
                } else item { ShelfView(shelf) }
            }
            a.description?.let { d ->
                item { ShelfHeader("About") }
                item { Text(d, color = Muted, modifier = Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

// ---- Playlist ----

@Composable
fun PlaylistScreen(id: String) {
    val app = LocalApp.current
    val (load, retry) = rememberLoad(id) { app.music.playlist(id) }
    val cur by app.hub.queue.collectAsState()
    val extra = remember(load) { mutableStateListOf<Track>() }
    var token by remember(load) { mutableStateOf((load as? Load.Ready<rs.ytm.mobile.data.PlaylistPage>)?.value?.continuation) }
    val list = rememberLazyListState()
    LaunchedEffect(list, token) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 5 } ?: false }.collect { end ->
            val t = token
            if (end && t != null) {
                token = null
                runCatching { app.music.playlistMore(t) }.onSuccess { (more, next) -> extra.addAll(more); token = next }
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("")
        LoadView(load, retry) { p ->
            val all = p.tracks + extra
            val playable = id.startsWith("PL") || id.startsWith("OLAK") || id.startsWith("RD") || id == "LM"
            LazyColumn(state = list, contentPadding = PaddingValues(bottom = BottomSpace)) {
                item { Hero(p.thumbs, p.title, listOfNotNull(p.author, p.subtitle).joinToString(" • ")) }
                item {
                    PlayButtons(
                        onPlay = { if (playable && all.size > 99) app.hub.playPlaylist(p.id) else app.hub.play(all) },
                        onShuffle = { if (playable && all.size > 99) app.hub.playPlaylist(p.id, shuffle = true) else app.hub.play(all.shuffled()) },
                    )
                }
                itemsIndexed(all) { i, t -> TrackRow(t, playing = cur.current?.id == t.id) { app.hub.play(all, i) } }
            }
        }
    }
}

// ---- Browse (moods, genres, charts, new releases, "More") ----

@Composable
fun BrowseScreen(browseId: String, params: String?, title: String) {
    val app = LocalApp.current
    val (load, retry) = rememberLoad(browseId, params) { app.music.browseShelves(browseId, params) }
    Column(Modifier.fillMaxSize()) {
        TopBar((load as? Load.Ready)?.value?.first?.ifEmpty { null } ?: title)
        LoadView(load, retry) { (_, shelves) ->
            val grid = shelves.size == 1 && !shelves[0].isSongList
            if (grid) {
                val open = rememberOpen()
                LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = BottomSpace)) {
                    items(shelves[0].items) { ItemCard(it, width = 200.dp) { open(it) } }
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) { items(shelves) { ShelfView(it) } }
            }
        }
    }
}

package rs.ytm.mobile.ui

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Explicit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import rs.ytm.mobile.App
import rs.ytm.mobile.data.Item
import rs.ytm.mobile.data.ItemKind
import rs.ytm.mobile.data.Shelf
import rs.ytm.mobile.data.Thumb
import rs.ytm.mobile.data.Track
import rs.ytm.mobile.data.best

val LocalApp = staticCompositionLocalOf<App> { error("no app") }
val LocalNav = staticCompositionLocalOf<Nav> { error("no nav") }

/** What a track's menu was opened for. */
val LocalMenu = staticCompositionLocalOf<(Track) -> Unit> { {} }

@Composable
fun Artwork(thumbs: List<Thumb>, modifier: Modifier = Modifier, size: Int = 360, round: Dp = 6.dp, circle: Boolean = false) {
    val shape = if (circle) CircleShape else RoundedCornerShape(round)
    AsyncImage(
        model = thumbs.best(size),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.clip(shape).background(Surface2),
    )
}

/** Loading, failure with a retry, or the content. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Failed(val message: String) : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
}

@Composable
fun <T> rememberLoad(vararg keys: Any?, block: suspend () -> T): Pair<Load<T>, () -> Unit> {
    var state by remember(*keys) { mutableStateOf<Load<T>>(Load.Loading) }
    var attempt by remember(*keys) { mutableIntStateOf(0) }
    LaunchedEffect(*keys, attempt) {
        state = Load.Loading
        state = runCatching { block() }.fold({ Load.Ready(it) }, { Load.Failed(it.message ?: it.javaClass.simpleName) })
    }
    return state to { attempt++ }
}

@Composable
fun <T> LoadView(load: Load<T>, retry: () -> Unit, content: @Composable (T) -> Unit) {
    when (load) {
        Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = LocalAccent.current) }
        is Load.Failed -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Couldn't load this", style = MaterialTheme.typography.titleMedium)
                Text(load.message, color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                Button(onClick = retry) { Text("Try again") }
            }
        }
        is Load.Ready -> content(load.value)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    track: Track,
    modifier: Modifier = Modifier,
    index: Int? = null,
    playing: Boolean = false,
    showArt: Boolean = true,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val menu = LocalMenu.current
    Row(
        modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = { menu(track) })
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (index != null && !showArt) {
            Text("$index", color = Muted, modifier = Modifier.width(32.dp), style = MaterialTheme.typography.bodyMedium)
        }
        if (showArt) {
            Box {
                Artwork(track.thumbs, Modifier.size(52.dp), size = 120, round = 4.dp)
                if (playing) Box(Modifier.size(52.dp).clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                    Equalizer(LocalAccent.current)
                }
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (playing) LocalAccent.current else Color.White,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (track.explicit) Icon(Icons.Default.Explicit, null, tint = Muted, modifier = Modifier.size(14.dp).padding(end = 2.dp))
                Text(subtitle ?: listOfNotNull(track.artistLine.ifEmpty { null }, track.duration?.let(::fmtSecs)).joinToString(" • "), maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (trailing != null) trailing() else IconButton(onClick = { menu(track) }) { Icon(Icons.Default.MoreVert, "More", tint = Muted) }
    }
}

@Composable
fun Equalizer(color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom, modifier = Modifier.height(16.dp)) {
        listOf(10, 16, 7).forEach { Box(Modifier.width(3.dp).height(it.dp).background(color, RoundedCornerShape(1.dp))) }
    }
}

fun fmtSecs(s: Int): String = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
fun fmtMs(ms: Long) = fmtSecs((ms / 1000).toInt().coerceAtLeast(0))

/** Opening or playing an item. */
@Composable
fun rememberOpen(): (Item) -> Unit {
    val app = LocalApp.current
    val nav = LocalNav.current
    return remember(app, nav) {
        { item: Item ->
            when {
                item.track != null -> app.hub.playRadio(item.track)
                item.params != null -> nav.open(Screen.Browse(item.browseId ?: "", item.params, item.title))
                item.kind == ItemKind.Artist -> item.browseId?.let { nav.open(Screen.Artist(it)) }
                item.kind == ItemKind.Album || item.kind == ItemKind.Single || item.kind == ItemKind.Ep -> item.browseId?.let { nav.open(Screen.Album(it)) }
                item.kind == ItemKind.Podcast -> item.browseId?.let { nav.open(Screen.Playlist(it)) }
                else -> (item.browseId ?: item.playlistId)?.let { nav.open(Screen.Playlist(it)) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ItemCard(item: Item, width: Dp = 150.dp, onClick: () -> Unit) {
    val menu = LocalMenu.current
    val circle = item.kind == ItemKind.Artist
    val wide = item.kind == ItemKind.Video
    val w = if (wide) width * 1.6f else width
    Column(
        Modifier
            .width(w)
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(onClick = onClick, onLongClick = { item.track?.let(menu) })
            .padding(4.dp),
        horizontalAlignment = if (circle) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Artwork(item.thumbs, Modifier.fillMaxWidth().aspectRatio(if (wide) 16f / 9f else 1f), size = 400, round = 8.dp, circle = circle)
        Spacer(Modifier.height(8.dp))
        Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        if (item.subtitle.isNotEmpty()) Text(item.subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Muted)
    }
}

@Composable
fun ShelfHeader(title: String, strapline: String? = null, onMore: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            if (strapline != null) Text(strapline.uppercase(), style = MaterialTheme.typography.labelSmall, color = Muted, letterSpacing = MaterialTheme.typography.labelSmall.letterSpacing)
            Text(title, style = SectionTitle)
        }
        if (onMore != null) TextButton(onClick = onMore) { Text("More", color = Color.White) }
    }
}

/** A shelf: songs as swipeable columns of four (as YouTube Music's quick picks), the rest as cards. */
@Composable
fun ShelfView(shelf: Shelf) {
    val open = rememberOpen()
    val nav = LocalNav.current
    val app = LocalApp.current
    val current by app.hub.queue.collectAsState()
    if (shelf.title.isNotEmpty() || shelf.strapline != null) {
        ShelfHeader(shelf.title, shelf.strapline, shelf.moreBrowseId?.let { id -> { nav.open(if (id.startsWith("VL")) Screen.Playlist(id) else Screen.Browse(id, shelf.moreParams, shelf.title)) } })
    }
    if (shelf.isSongList && shelf.items.size > 4) {
        val pages = shelf.items.chunked(4)
        val pager = rememberPagerState { pages.size }
        HorizontalPager(pager, pageSize = PageSize.Fixed(330.dp), contentPadding = PaddingValues(end = 40.dp)) { p ->
            Column {
                pages[p].forEach { item ->
                    val t = item.track!!
                    TrackRow(t, playing = current.current?.id == t.id) { open(item) }
                }
            }
        }
    } else if (shelf.isSongList) {
        shelf.items.forEach { item -> TrackRow(item.track!!, playing = current.current?.id == item.track.id) { open(item) } }
    } else {
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(shelf.items) { item -> ItemCard(item) { open(item) } }
        }
    }
}

/** The long-press menu for a song. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackMenu(track: Track, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pickPlaylist by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Surface1) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(track.thumbs, Modifier.size(56.dp), size = 120)
            Spacer(Modifier.width(14.dp))
            Column {
                Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(track.artistLine, color = Muted, maxLines = 1)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        if (!pickPlaylist) {
            MenuRow(Icons.Default.SkipNext, "Play next") { app.hub.playNext(track); onDismiss() }
            MenuRow(Icons.AutoMirrored.Filled.QueueMusic, "Add to queue") { app.hub.addToQueue(track); onDismiss() }
            MenuRow(Icons.Default.Radio, "Start radio") { app.hub.playRadio(track); onDismiss() }
            if (app.account.session() != null) MenuRow(Icons.AutoMirrored.Filled.PlaylistAdd, "Save to playlist") { pickPlaylist = true }
            track.album?.id?.let { id -> MenuRow(Icons.Default.Album, "Go to album") { nav.open(Screen.Album(id)); onDismiss() } }
            track.artists.firstOrNull { it.id != null }?.let { a -> MenuRow(Icons.Default.Person, "Go to ${a.name}") { nav.open(Screen.Artist(a.id!!)); onDismiss() } }
            MenuRow(Icons.Default.Share, "Share") {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://music.youtube.com/watch?v=${track.id}")
                context.startActivity(Intent.createChooser(send, null))
                onDismiss()
            }
        } else {
            val (load, retry) = rememberLoad("playlists") { app.music.libraryPlaylists().filter { it.browseId?.startsWith("VLLM") != true && it.browseId?.startsWith("VL") == true } }
            Box(Modifier.height(360.dp)) {
                LoadView(load, retry) { lists ->
                    androidx.compose.foundation.lazy.LazyColumn {
                        items(lists) { pl ->
                            ListItem(
                                headlineContent = { Text(pl.title) },
                                leadingContent = { Artwork(pl.thumbs, Modifier.size(44.dp), size = 100) },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clickable {
                                    scope.launch {
                                        runCatching { app.music.addToPlaylist(pl.browseId!!, track.id) }
                                            .onSuccess { app.hub.say("Saved to ${pl.title}") }
                                            .onFailure { app.hub.say("Couldn't save: ${it.message}") }
                                    }
                                    onDismiss()
                                },
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun MenuRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        leadingContent = { Icon(icon, null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

/** Play and shuffle, for albums and playlists. */
@Composable
fun PlayButtons(onPlay: () -> Unit, onShuffle: () -> Unit, extra: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = onPlay, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.PlaylistPlay, null)
            Spacer(Modifier.width(6.dp))
            Text("Play")
        }
        androidx.compose.material3.FilledTonalButton(onClick = onShuffle, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.Shuffle, null)
            Spacer(Modifier.width(6.dp))
            Text("Shuffle")
        }
        extra?.invoke()
    }
}

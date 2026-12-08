package rs.ytm.mobile.ui

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import rs.ytm.mobile.data.LyricLine
import rs.ytm.mobile.data.best
import rs.ytm.mobile.playback.PlayerHub

/** The player's position, polled while it's on screen. */
@Composable
fun rememberPosition(): Pair<Long, Long> {
    val hub = LocalApp.current.hub
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    LaunchedEffect(hub) {
        while (true) {
            pos = hub.player.currentPosition.coerceAtLeast(0)
            dur = hub.player.duration.takeIf { it > 0 } ?: ((hub.queue.value.current?.duration ?: 0) * 1000L)
            delay(200)
        }
    }
    return pos to dur
}

@Composable
fun MiniPlayer(onOpen: () -> Unit) {
    val app = LocalApp.current
    val hub = app.hub
    val q by hub.queue.collectAsState()
    val playing by hub.playing.collectAsState()
    val buffering by hub.buffering.collectAsState()
    val jam by app.jam.ui.collectAsState()
    val t = q.current ?: return
    val (pos, dur) = rememberPosition()
    var drag by remember { mutableFloatStateOf(0f) }
    Column(
        Modifier
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(lerp(Surface2, LocalAccent.current, 0.18f))
            .clickable(onClick = onOpen)
            .pointerInput(Unit) { detectVerticalDragGestures(onDragEnd = { if (drag < -40) onOpen(); drag = 0f }) { _, dy -> drag += dy } },
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(t.thumbs, Modifier.size(44.dp), size = 120, round = 6.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                Text(if (jam != null) "Jam • ${t.artistLine}" else t.artistLine, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            Box(contentAlignment = Alignment.Center) {
                if (buffering) CircularProgressIndicator(Modifier.size(36.dp), strokeWidth = 2.dp, color = LocalAccent.current)
                IconButton(onClick = { hub.toggle() }) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/pause") }
            }
            IconButton(onClick = { hub.next() }) { Icon(Icons.Default.SkipNext, "Next") }
        }
        LinearProgressIndicator(
            progress = { if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f },
            modifier = Modifier.fillMaxWidth().height(2.dp),
            color = LocalAccent.current,
            trackColor = Color.White.copy(alpha = 0.1f),
            drawStopIndicator = {},
        )
    }
}

private enum class Pane { Art, Lyrics }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullPlayer(onClose: () -> Unit) {
    val app = LocalApp.current
    val hub = app.hub
    val nav = LocalNav.current
    val context = LocalContext.current
    val q by hub.queue.collectAsState()
    val playing by hub.playing.collectAsState()
    val buffering by hub.buffering.collectAsState()
    val shuffle by hub.shuffle.collectAsState()
    val repeat by hub.repeat.collectAsState()
    val liked by hub.liked.collectAsState()
    val sleepAt by hub.sleepAt.collectAsState()
    val jam by app.jam.ui.collectAsState()
    val t = q.current
    if (t == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val (pos, dur) = rememberPosition()
    var seeking by remember { mutableStateOf<Float?>(null) }
    var pane by remember { mutableStateOf(Pane.Art) }
    var queueOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var sleepOpen by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val accent = LocalAccent.current

    Box(
        Modifier
            .fillMaxSize()
            .background(Background)
            .pointerInput(Unit) { detectVerticalDragGestures(onDragEnd = { if (drag > 120) onClose(); drag = 0f }) { _, dy -> drag += dy } },
    ) {
        // Backdrop: the artwork, blurred, under a gradient of the song's color.
        AsyncImage(t.thumbs.best(200), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().blur(60.dp), alpha = 0.55f)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.25f), Background.copy(alpha = 0.75f), Background))))
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp)) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Default.KeyboardArrowDown, "Close", modifier = Modifier.size(30.dp)) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (jam != null) "LISTENING TOGETHER" else "NOW PLAYING", style = MaterialTheme.typography.labelSmall, color = Muted, letterSpacing = 1.5.sp)
                    jam?.let { j -> Text(if (j.host) "Jam ${j.code} • ${j.members.size} listening" else "Following ${j.hostName ?: "the host"}", style = MaterialTheme.typography.labelMedium, color = accent) }
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "More") }
                    DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                        t.album?.id?.let { id -> DropdownMenuItem(text = { Text("Go to album") }, onClick = { menuOpen = false; nav.open(Screen.Album(id)) }) }
                        t.artists.firstOrNull { it.id != null }?.let { a -> DropdownMenuItem(text = { Text("Go to ${a.name}") }, onClick = { menuOpen = false; nav.open(Screen.Artist(a.id!!)) }) }
                        DropdownMenuItem(text = { Text("Start radio") }, onClick = { menuOpen = false; hub.playRadio(t) })
                        DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Default.Share, null) }, onClick = {
                            menuOpen = false
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://music.youtube.com/watch?v=${t.id}"), null))
                        })
                    }
                }
            }
            AnimatedContent(pane, modifier = Modifier.weight(1f), label = "pane") { p ->
                when (p) {
                    Pane.Art -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val scale by animateFloatAsState(if (playing) 1f else 0.88f, label = "art")
                        AsyncImage(
                            t.thumbs.best(1080), null, contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().aspectRatio(1f).scale(scale).clip(RoundedCornerShape(14.dp)).background(Surface2).clickable { pane = Pane.Lyrics },
                        )
                    }
                    Pane.Lyrics -> LyricsView(pos) { pane = Pane.Art }
                }
            }
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        t.artistLine, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.clickable(enabled = t.artists.any { it.id != null }) { nav.open(Screen.Artist(t.artists.first { it.id != null }.id!!)) },
                    )
                }
                IconButton(onClick = { hub.toggleLike() }) {
                    Icon(if (liked == true) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Like", tint = if (liked == true) accent else Color.White)
                }
            }
            Spacer(Modifier.height(8.dp))
            Slider(
                value = seeking ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f,
                onValueChange = { seeking = it },
                onValueChangeFinished = { seeking?.let { hub.seek((it * dur).toLong()) }; seeking = null },
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.2f)),
            )
            Row(Modifier.fillMaxWidth()) {
                Text(fmtMs(seeking?.let { (it * dur).toLong() } ?: pos), color = Muted, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.weight(1f))
                Text(fmtMs(dur), color = Muted, style = MaterialTheme.typography.labelMedium)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { hub.toggleShuffle() }) { Icon(Icons.Default.Shuffle, "Shuffle", tint = if (shuffle) accent else Color.White.copy(alpha = 0.8f)) }
                IconButton(onClick = { hub.previous() }, modifier = Modifier.size(56.dp)) { Icon(Icons.Default.SkipPrevious, "Previous", modifier = Modifier.size(38.dp)) }
                Box(contentAlignment = Alignment.Center) {
                    FilledIconButton(onClick = { hub.toggle() }, modifier = Modifier.size(76.dp), shape = CircleShape, colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White, contentColor = Color.Black)) {
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/pause", modifier = Modifier.size(40.dp))
                    }
                    if (buffering) CircularProgressIndicator(Modifier.size(80.dp), strokeWidth = 2.dp, color = accent)
                }
                IconButton(onClick = { hub.next() }, modifier = Modifier.size(56.dp)) { Icon(Icons.Default.SkipNext, "Next", modifier = Modifier.size(38.dp)) }
                IconButton(onClick = { hub.cycleRepeat() }) {
                    Icon(if (repeat == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat, "Repeat", tint = if (repeat != Player.REPEAT_MODE_OFF) accent else Color.White.copy(alpha = 0.8f))
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceAround) {
                BarButton(Icons.Default.Lyrics, "Lyrics", pane == Pane.Lyrics) { pane = if (pane == Pane.Lyrics) Pane.Art else Pane.Lyrics }
                BarButton(Icons.AutoMirrored.Filled.QueueMusic, "Up next", false) { queueOpen = true }
                BarButton(Icons.Default.Groups, if (jam != null) "Jam ${jam!!.code}" else "Jam", jam != null) { onClose(); nav.select(Tab.Jam) }
                BarButton(Icons.Default.Bedtime, sleepAt?.let { "${((it - System.currentTimeMillis()) / 60000 + 1)} min" } ?: "Sleep", sleepAt != null) { sleepOpen = true }
            }
        }
    }
    if (queueOpen) QueueSheet { queueOpen = false }
    if (sleepOpen) SleepSheet(hub) { sleepOpen = false }
}

@Composable
private fun BarButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, label, tint = if (on) LocalAccent.current else Color.White.copy(alpha = 0.85f))
        Text(label, style = MaterialTheme.typography.labelSmall, color = if (on) LocalAccent.current else Muted, maxLines = 1)
    }
}

@Composable
private fun LyricsView(pos: Long, onTap: () -> Unit) {
    val hub = LocalApp.current.hub
    val state by hub.lyrics.collectAsState()
    val q by hub.queue.collectAsState()
    LaunchedEffect(q.current?.id) { hub.loadLyrics() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (val s = state) {
            PlayerHub.LyricsState.None, PlayerHub.LyricsState.Loading -> CircularProgressIndicator(color = LocalAccent.current)
            PlayerHub.LyricsState.Missing -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No lyrics for this song", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onTap) { Text("Show artwork") }
            }
            is PlayerHub.LyricsState.Ready -> SyncedLyrics(s.lyrics.lines, s.lyrics.source, pos)
        }
    }
}

@Composable
private fun SyncedLyrics(lines: List<LyricLine>, source: String, pos: Long) {
    val hub = LocalApp.current.hub
    val synced = lines.any { it.startMs != null }
    val active = if (synced) lines.indexOfLast { (it.startMs ?: Long.MAX_VALUE) <= pos + 150 } else -1
    val list = rememberLazyListState()
    LaunchedEffect(active) { if (active >= 0) list.animateScrollToItem((active - 2).coerceAtLeast(0)) }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 24.dp)) {
        itemsIndexed(lines) { i, l ->
            val now = i == active
            val past = synced && i < active
            Text(
                l.text.ifBlank { "♪" },
                fontSize = if (synced) 24.sp else 18.sp,
                lineHeight = if (synced) 32.sp else 26.sp,
                fontWeight = if (synced) FontWeight.ExtraBold else FontWeight.Medium,
                color = when {
                    !synced -> Color.White.copy(alpha = 0.9f)
                    now -> Color.White
                    past -> Color.White.copy(alpha = 0.45f)
                    else -> Color.White.copy(alpha = 0.3f)
                },
                modifier = Modifier.fillMaxWidth().clickable(enabled = l.startMs != null) { l.startMs?.let(hub::seek) }.padding(vertical = 8.dp),
            )
        }
        item { Text("Lyrics from $source", color = Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 16.dp)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(onDismiss: () -> Unit) {
    val hub = LocalApp.current.hub
    val q by hub.queue.collectAsState()
    val shuffle by hub.shuffle.collectAsState()
    val order = remember(q, shuffle) { hub.playOrder() }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = order.indexOf(q.index).coerceAtLeast(0))
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Surface1) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Up next", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { hub.clearUpcoming() }) { Text("Clear") }
        }
        LazyColumn(state = list, modifier = Modifier.fillMaxHeight(0.8f)) {
            itemsIndexed(order, key = { _, i -> "${q.tracks.getOrNull(i)?.id}-$i" }) { pos, i ->
                val t = q.tracks.getOrNull(i) ?: return@itemsIndexed
                val cur = i == q.index
                TrackRow(
                    t,
                    playing = cur,
                    trailing = {
                        if (!cur) Row {
                            if (!shuffle && pos > 0) IconButton(onClick = { hub.move(i, order[pos - 1]) }) { Icon(Icons.Default.ArrowUpward, "Move up", tint = Muted) }
                            IconButton(onClick = { hub.removeAt(i) }) { Icon(Icons.Default.Close, "Remove", tint = Muted) }
                        }
                    },
                ) { hub.jump(i) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SleepSheet(hub: PlayerHub, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Surface1) {
        Text("Sleep timer", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        listOf(5, 15, 30, 45, 60, 90).forEach { m -> MenuRow(Icons.Default.Bedtime, "$m minutes") { hub.setSleepTimer(m); hub.say("Pausing in $m minutes"); onDismiss() } }
        if (hub.sleepAt.value != null) MenuRow(Icons.Default.Close, "Turn off") { hub.setSleepTimer(null); onDismiss() }
        Spacer(Modifier.height(24.dp))
    }
}

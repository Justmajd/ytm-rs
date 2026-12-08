package rs.ytm.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import rs.ytm.mobile.App
import rs.ytm.mobile.MainActivity
import rs.ytm.mobile.data.Track
import rs.ytm.mobile.data.best
import rs.ytm.mobile.jam.Jam

@Composable
fun AppRoot(app: App, activity: MainActivity) {
    val nav = remember { Nav() }
    val q by app.hub.queue.collectAsState()
    val jam by app.jam.ui.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var menuFor by remember { mutableStateOf<Track?>(null) }
    val incoming by activity.incoming.collectAsState()

    LaunchedEffect(Unit) { app.hub.messages.collect { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(it) } }

    // Links the app was opened with: a jam to join, or a song/playlist to play.
    LaunchedEffect(incoming) {
        val text = incoming ?: return@LaunchedEffect
        activity.incoming.value = null
        val code = Jam.codeInLink(text)
        if (code != null) {
            if (app.jam.ui.value?.code == code) return@LaunchedEffect nav.select(Tab.Jam)
            if (app.jam.active) {
                app.hub.say("Leave this jam to join the one in the link")
                return@LaunchedEffect nav.select(Tab.Jam)
            }
            app.jam.join(code, app.settings.jamName.ifEmpty { app.account.profile.value?.name ?: "Guest" })
            nav.select(Tab.Jam)
            return@LaunchedEffect
        }
        val o = app.music.parseLink(text) ?: return@LaunchedEffect app.hub.say("That link isn't a song, playlist or jam")
        when {
            o.track != null && o.playlistId != null -> app.hub.playPlaylist(o.playlistId, startVideoId = o.track.id)
            o.track != null -> app.hub.playRadio(o.track)
            o.playlistId != null -> nav.open(Screen.Playlist(o.playlistId))
            o.browseId != null -> nav.open(if (o.browseId.startsWith("MPRE")) Screen.Album(o.browseId) else Screen.Artist(o.browseId))
        }
    }

    BackHandler(enabled = nav.playerOpen || nav.stack.size > 1 || nav.tab != Tab.Home) { nav.back() }

    YtmTheme(q.current?.thumbs?.best(200)) {
        CompositionLocalProvider(LocalApp provides app, LocalNav provides nav, LocalMenu provides { t: Track -> menuFor = t }) {
            androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = Background, contentColor = Color.White) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize()) {
                    when (val s = nav.top) {
                        Screen.Root -> when (nav.tab) {
                            Tab.Home -> HomeScreen()
                            Tab.Explore -> ExploreScreen()
                            Tab.Search -> SearchScreen()
                            Tab.Library -> LibraryScreen()
                            Tab.Jam -> JamScreen()
                        }
                        is Screen.Album -> AlbumScreen(s.browseId)
                        is Screen.Artist -> ArtistScreen(s.browseId)
                        is Screen.Playlist -> PlaylistScreen(s.id)
                        is Screen.Browse -> BrowseScreen(s.browseId, s.params, s.title)
                        Screen.SignIn -> SignInScreen()
                        Screen.Settings -> SettingsScreen()
                    }
                }
                Column(Modifier.align(Alignment.BottomCenter)) {
                    SnackbarHost(snackbar, Modifier.padding(horizontal = 8.dp))
                    if (q.current != null) MiniPlayer { nav.playerOpen = true }
                    NavigationBar(containerColor = Background.copy(alpha = 0.96f), tonalElevation = 0.dp) {
                        Tab.entries.forEach { t ->
                            val sel = nav.tab == t
                            NavigationBarItem(
                                selected = sel,
                                onClick = { nav.select(t) },
                                icon = {
                                    val icon = when (t) {
                                        Tab.Home -> if (sel) Icons.Filled.Home else Icons.Outlined.Home
                                        Tab.Explore -> if (sel) Icons.Filled.Explore else Icons.Outlined.Explore
                                        Tab.Search -> Icons.Filled.Search
                                        Tab.Library -> Icons.Filled.LibraryMusic
                                        Tab.Jam -> if (sel) Icons.Filled.Groups else Icons.Outlined.Groups
                                    }
                                    if (t == Tab.Jam && jam != null) BadgedBox(badge = { Badge(containerColor = LocalAccent.current) { Text("${jam!!.members.size}") } }) { Icon(icon, t.label) }
                                    else Icon(icon, t.label)
                                },
                                label = { Text(t.label) },
                                colors = NavigationBarItemDefaults.colors(indicatorColor = LocalAccent.current.copy(alpha = 0.22f), selectedIconColor = Color.White, unselectedIconColor = Muted, selectedTextColor = Color.White, unselectedTextColor = Muted),
                            )
                        }
                    }
                }
                AnimatedVisibility(
                    visible = nav.playerOpen && q.current != null,
                    enter = slideInVertically(tween(320)) { it },
                    exit = slideOutVertically(tween(260)) { it },
                ) { FullPlayer { nav.playerOpen = false } }
            }
            }
            menuFor?.let { TrackMenu(it) { menuFor = null } }
        }
    }
}

package rs.ytm.mobile.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import rs.ytm.mobile.data.ItemKind
import rs.ytm.mobile.data.Thumb

private enum class LibTab(val label: String) { Playlists("Playlists"), Liked("Liked songs"), Albums("Albums"), Artists("Artists"), History("History") }

@Composable
fun LibraryScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val session by app.account.signedIn.collectAsState()
    val profile by app.account.profile.collectAsState()
    var tab by rememberSaveable { mutableStateOf(LibTab.Playlists) }
    LaunchedEffect(session?.cookie?.length) {
        if (session != null && profile == null) runCatching { app.music.accountProfile() }.getOrNull()?.let(app.account::setProfile)
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("Library", back = false) {
            profile?.photo?.let { Artwork(listOf(Thumb(it, 88, 88)), Modifier.size(30.dp), size = 88, circle = true) }
            IconButton(onClick = { nav.open(Screen.Settings) }) { Icon(Icons.Default.Settings, "Settings") }
        }
        if (session == null) {
            Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Default.Favorite, null, tint = LocalAccent.current, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(16.dp))
                Text("Your playlists, likes and history", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Text("Sign in with your Google account to see your YouTube Music library and like songs.", color = Muted, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 12.dp))
                Button(onClick = { nav.open(Screen.SignIn) }) { Text("Sign in") }
            }
            return
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(LibTab.entries) { t -> FilterChip(selected = tab == t, onClick = { tab = t }, label = { Text(t.label) }) }
        }
        val open = rememberOpen()
        val cur by app.hub.queue.collectAsState()
        when (tab) {
            LibTab.Liked -> {
                val (load, retry) = rememberLoad("liked") { app.music.playlist("LM") }
                LoadView(load, retry) { p ->
                    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
                        item { PlayButtons(onPlay = { app.hub.play(p.tracks) }, onShuffle = { app.hub.play(p.tracks.shuffled()) }) }
                        itemsIndexed(p.tracks) { i, t -> TrackRow(t, playing = cur.current?.id == t.id) { app.hub.play(p.tracks, i) } }
                    }
                }
            }
            LibTab.History -> {
                val (load, retry) = rememberLoad("history") { app.music.history() }
                LoadView(load, retry) { tracks ->
                    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
                        items(tracks) { t -> TrackRow(t, playing = cur.current?.id == t.id) { app.hub.playRadio(t) } }
                    }
                }
            }
            else -> {
                val (load, retry) = rememberLoad(tab) {
                    when (tab) {
                        LibTab.Albums -> app.music.libraryAlbums()
                        LibTab.Artists -> app.music.libraryArtists()
                        else -> app.music.libraryPlaylists()
                    }
                }
                LoadView(load, retry) { list ->
                    LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
                        items(list.filter { it.kind != ItemKind.Song && it.title.isNotEmpty() }) { item -> ResultRow(item, null) { open(item) } }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SignInScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var done by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar("Sign in")
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                CookieManager.getInstance().setAcceptCookie(true)
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) {
                            if (done || !url.startsWith("https://music.youtube.com")) return
                            val cookie = CookieManager.getInstance().getCookie("https://music.youtube.com") ?: return
                            if (app.account.signIn(cookie)) {
                                done = true
                                scope.launch {
                                    runCatching { app.music.accountProfile() }.getOrNull()?.let(app.account::setProfile)
                                    app.hub.say("Signed in")
                                    nav.back()
                                }
                            }
                        }
                    }
                    loadUrl("https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=true&continue=" + Uri.encode("https://www.youtube.com/signin?action_handle_signin=true&next=https%3A%2F%2Fmusic.youtube.com%2F"))
                }
            },
        )
    }
}

@Composable
fun SettingsScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val profile by app.account.profile.collectAsState()
    val session by app.account.signedIn.collectAsState()
    var autoplay by remember { mutableStateOf(app.settings.autoplay) }
    var normalize by remember { mutableStateOf(app.settings.normalize) }
    Column(Modifier.fillMaxSize()) {
        TopBar("Settings")
        LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
            item { ShelfHeader("Account") }
            item {
                if (session != null) {
                    ListItem(
                        headlineContent = { Text(profile?.name ?: "Signed in") },
                        supportingContent = { profile?.handle?.let { Text(it) } },
                        leadingContent = { profile?.photo?.let { Artwork(listOf(Thumb(it, 88, 88)), Modifier.size(40.dp), circle = true) } },
                        trailingContent = { OutlinedButton(onClick = { app.account.signOut(); app.hub.say("Signed out") }) { Text("Sign out") } },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                } else {
                    ListItem(
                        headlineContent = { Text("Not signed in") },
                        supportingContent = { Text("Sign in for your library, likes and personalized home") },
                        trailingContent = { Button(onClick = { nav.open(Screen.SignIn) }) { Text("Sign in") } },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }
            item { ShelfHeader("Playback") }
            item {
                Toggle("Autoplay", "When the queue ends, keep playing similar songs", autoplay) {
                    autoplay = it; app.settings.autoplay = it; app.hub.autoplay = it
                }
            }
            item {
                Toggle("Normalize volume", "Turn loud songs down to the same loudness, as YouTube does", normalize) {
                    normalize = it; app.settings.normalize = it; app.hub.normalize = it
                }
            }
            item { ShelfHeader("About") }
            item {
                ListItem(
                    headlineContent = { Text("ytm-rs mobile") },
                    supportingContent = { Text("An Android port of ytm-rs. Free software under GPL-3.0. Jams work with desktop ytm-rs.") },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/grapedjuice/ytm-rs"))) },
                )
            }
        }
    }
}

@Composable
private fun Toggle(title: String, desc: String, on: Boolean, set: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.Medium) },
        supportingContent = { Text(desc) },
        trailingContent = { Switch(checked = on, onCheckedChange = set) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.fillMaxWidth().clickable { set(!on) },
    )
}

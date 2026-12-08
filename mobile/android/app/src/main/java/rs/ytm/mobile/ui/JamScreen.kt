package rs.ytm.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rs.ytm.mobile.jam.Jam
import rs.ytm.mobile.jam.JamController

@Composable
fun JamScreen() {
    val app = LocalApp.current
    val ui by app.jam.ui.collectAsState()
    Column(Modifier.fillMaxSize()) {
        TopBar("Listen together", back = false)
        val j = ui
        if (j == null) JamStart() else JamRoom(j)
    }
}

@Composable
private fun JamStart() {
    val app = LocalApp.current
    val profile by app.account.profile.collectAsState()
    var name by remember { mutableStateOf(app.settings.jamName.ifEmpty { profile?.name ?: "" }) }
    var code by remember { mutableStateOf("") }
    val valid = Jam.normalizeCode(code)
    val accent = LocalAccent.current
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = BottomSpace), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Brush.linearGradient(listOf(accent.copy(alpha = 0.5f), Surface2))).padding(20.dp)) {
                Column {
                    Icon(Icons.Default.Groups, null, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("Start a jam", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "Friends hear what you play, at the same moment. Everyone listens on their own phone or computer — the jam works with desktop ytm-rs too — and anyone can add songs.",
                        color = Color.White.copy(alpha = 0.85f),
                    )
                }
            }
        }
        item {
            OutlinedTextField(name, { name = it.take(32) }, label = { Text("Your name") }, supportingText = { Text("What others in the jam see") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Surface1).padding(16.dp)) {
                Text("Host a jam", style = MaterialTheme.typography.titleMedium)
                Text("You get a code and a link to share. You control playback.", color = Muted, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { app.settings.jamName = name; app.jam.host(name) }, modifier = Modifier.fillMaxWidth()) { Text("Start") }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Surface1).padding(16.dp)) {
                Text("Join a jam", style = MaterialTheme.typography.titleMedium)
                Text("Type the code from the host, or open the link they shared.", color = Muted, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    code, { code = it.uppercase().take(10) },
                    placeholder = { Text("ABC234") },
                    singleLine = true,
                    isError = code.length >= 6 && valid == null,
                    supportingText = { if (code.length >= 6 && valid == null) Text("Codes are 6 letters and numbers") },
                    textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 4.sp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.fillMaxWidth(),
                )
                FilledTonalButton(onClick = { valid?.let { app.settings.jamName = name; app.jam.join(it, name) } }, enabled = valid != null, modifier = Modifier.fillMaxWidth()) { Text("Join") }
            }
        }
    }
}

@Composable
private fun JamRoom(j: JamController.Ui) {
    val app = LocalApp.current
    val context = LocalContext.current
    val accent = LocalAccent.current
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = BottomSpace), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Brush.linearGradient(listOf(accent.copy(alpha = 0.45f), Surface2))).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    when (j.status) {
                        JamController.Status.Connecting -> "Connecting…"
                        JamController.Status.Reconnecting -> "Connection lost, reconnecting…"
                        JamController.Status.Connected -> if (j.host) "Share this code or link with friends" else "You're in the jam"
                    },
                    color = Color.White.copy(alpha = 0.85f),
                )
                Spacer(Modifier.height(8.dp))
                Text(j.code.chunked(3).joinToString(" "), fontSize = 44.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace, letterSpacing = 4.sp)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = {
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Jam code", j.code))
                        app.hub.say("Code copied")
                    }) { Icon(Icons.Default.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copy code") }
                    Button(onClick = {
                        val text = "Listen with me on ytm-rs: ${Jam.shareLink(j.code)} (code ${j.code})"
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                    }) { Icon(Icons.Default.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Share link") }
                }
            }
        }
        item {
            Text(
                when {
                    j.host -> "You control playback."
                    j.control && j.queueAllowed -> "You can add songs and control playback."
                    j.queueAllowed -> "Songs you play are added to the queue. The host controls playback."
                    j.control -> "You can control playback. The host turned off adding songs."
                    else -> "The host controls the queue and playback."
                },
                color = Muted,
            )
        }
        if (j.host) {
            item {
                Column(Modifier.clip(RoundedCornerShape(14.dp)).background(Surface1)) {
                    SwitchRow("Guests can add songs", "Songs they play go into the queue, right after the current one.", j.queueAllowed) { app.jam.setControl(j.control, it) }
                    SwitchRow("Guests can control playback", "Play and pause, skip, go back, seek, and jump to a song in the queue.", j.control) { app.jam.setControl(it, j.queueAllowed) }
                }
            }
        }
        item { Text("People • ${j.members.size} listening", style = MaterialTheme.typography.titleMedium) }
        items(j.members) { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(lerp(Surface2, accent, 0.4f)), contentAlignment = Alignment.Center) {
                    Text(m.name.take(1).uppercase(), fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                Text(m.name + if (m.id == j.you) " (you)" else "", modifier = Modifier.weight(1f))
                if (m.id == j.hostId) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Star, null, tint = accent, modifier = Modifier.size(16.dp))
                    Text(" Host", color = accent, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        item {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { app.jam.stop() }, modifier = Modifier.fillMaxWidth()) { Text(if (j.host) "End the jam" else "Leave the jam") }
            Text(
                if (j.host) "Everyone leaves; your music keeps playing." else "The music keeps playing here, on your own.",
                color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, desc: String, on: Boolean, set: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(desc) },
        trailingContent = { Switch(on, set) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

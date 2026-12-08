package rs.ytm.mobile.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap

val Background = Color(0xFF0B0B0F)
val Surface1 = Color(0xFF15151B)
val Surface2 = Color(0xFF1E1E26)
val Muted = Color(0xFFA1A1AA)
val DefaultAccent = Color(0xFFFF4D6D)

/** The current song's color, which tints the player and controls. */
val LocalAccent = staticCompositionLocalOf { DefaultAccent }

@Composable
fun YtmTheme(artwork: String?, content: @Composable () -> Unit) {
    val context = LocalContext.current
    var picked by remember { mutableStateOf(DefaultAccent) }
    LaunchedEffect(artwork) {
        if (artwork == null) return@LaunchedEffect
        val r = context.imageLoader.execute(ImageRequest.Builder(context).data(artwork).size(128).allowHardware(false).build())
        val bmp = (r as? SuccessResult)?.image?.toBitmap() ?: return@LaunchedEffect
        val p = Palette.from(bmp).generate()
        val c = p.vibrantSwatch?.rgb ?: p.lightVibrantSwatch?.rgb ?: p.dominantSwatch?.rgb ?: return@LaunchedEffect
        var col = Color(c)
        // Keep it readable on the dark background.
        if (col.luminance() < 0.18f) col = lerp(col, Color.White, 0.35f)
        picked = col
    }
    val accent by animateColorAsState(picked, tween(700), label = "accent")
    val scheme = darkColorScheme(
        primary = accent,
        onPrimary = if (accent.luminance() > 0.5f) Color.Black else Color.White,
        secondary = accent,
        background = Background,
        surface = Background,
        surfaceVariant = Surface2,
        surfaceContainer = Surface1,
        surfaceContainerHigh = Surface2,
        surfaceContainerHighest = Color(0xFF2A2A33),
        surfaceContainerLow = Surface1,
        secondaryContainer = accent.copy(alpha = 0.25f),
        onSecondaryContainer = Color.White,
        onSurface = Color.White,
        onSurfaceVariant = Muted,
        outline = Color(0xFF3F3F46),
    )
    val base = Typography()
    val type = base.copy(
        headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp),
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
    CompositionLocalProvider(LocalAccent provides accent) {
        MaterialTheme(colorScheme = scheme, typography = type, content = content)
    }
}

fun lerp(a: Color, b: Color, t: Float) = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = 1f,
)

val SectionTitle = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)

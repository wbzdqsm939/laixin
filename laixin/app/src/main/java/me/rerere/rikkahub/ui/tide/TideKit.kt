/* 来信 · 潮汐 | 与原稿共用色值、插画、图标和字体字形。 */
package me.rerere.rikkahub.ui.tide

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.theme.LocalStyleTokens
import me.rerere.rikkahub.ui.theme.PresetTheme
import me.rerere.rikkahub.ui.theme.inkDarkColorScheme
import me.rerere.rikkahub.ui.theme.inkLightColorScheme

internal val atSea: Boolean @Composable get() = LocalStyleTokens.current.coastalLayout
internal const val SEA_VISIBLE = "tide_show_sea"
internal const val SEA_RECENT = "tide_show_recent"
internal const val SEA_THOUGHTS = "tide_show_reasoning"
internal const val SEA_USER = "tide_user_heading"
internal const val SEA_STATS = "tide_stats"
internal val tideSans = FontFamily(Font(R.font.tide_sans400), Font(R.font.tide_sans550, FontWeight(550)))
internal val tideSerif = FontFamily(Font(R.font.tide_serif510, FontWeight(510)))
internal val tideItalic = FontFamily(Font(R.font.tide_ital470, FontWeight(470), FontStyle.Italic))
internal fun lettering(size: Float, weight: Int = 400, height: Float = size * 1.55f,
                      face: FontFamily = tideSans, tracking: Float = 0f) = TextStyle(
    fontFamily = face, fontStyle = if (face == tideItalic) FontStyle.Italic else FontStyle.Normal,
    fontSize = size.sp, fontWeight = FontWeight(weight), lineHeight = height.sp, letterSpacing = tracking.sp,
)
internal val tideTypography by lazy {
    Typography(
        headlineSmall = lettering(24f, 580, 32f), titleLarge = lettering(21f, 580, 30f, tracking = .6f),
        titleMedium = lettering(16f, 560, 24f), titleSmall = lettering(15f, 540, 22f),
        bodyLarge = lettering(16f, height = 25f), bodyMedium = lettering(14f, height = 22f),
        bodySmall = lettering(12.4f, height = 19f), labelLarge = lettering(14f, 520),
        labelMedium = lettering(12.5f, 500), labelSmall = lettering(11.5f),
    )
}

private fun scheme(dark: Boolean, accent: Color, shade: Color): ColorScheme {
    fun pair(light: Long, night: Long) = Color(if (dark) night else light)
    val bg = pair(0xfffbfcfc, 0xff101922)
    val paper = pair(0xffffffff, 0xff192532)
    val ink = pair(0xff162d36, 0xffeaf0f5)
    val soft = pair(0xfff1f5f5, 0xff1d2a38)
    val inverse = pair(0xffffffff, 0xff10242b)
    return (if (dark) inkDarkColorScheme() else inkLightColorScheme()).copy(
        primary = accent, onPrimary = inverse, primaryContainer = shade, onPrimaryContainer = ink,
        secondary = pair(0xff405660, 0xffc4d1dc), onSecondary = inverse,
        secondaryContainer = shade, onSecondaryContainer = ink, tertiary = accent,
        onTertiary = inverse, tertiaryContainer = shade, onTertiaryContainer = ink,
        surface = paper, onSurface = ink, onSurfaceVariant = pair(0xff60747d, 0xffa5b7c5),
        surfaceVariant = soft, background = bg, onBackground = ink, surfaceTint = accent,
        surfaceContainerLowest = paper, surfaceContainerLow = bg, surfaceContainer = soft,
        surfaceContainerHigh = pair(0xffedf2f3, 0xff202e3b), surfaceContainerHighest = pair(0xffe7edef, 0xff273746),
        outlineVariant = pair(0x1e395764, 0x1ec6dcf0), outline = pair(0xff839297, 0xff8399af),
    )
}
internal val swatchNames = listOf("海松", "雾蓝", "蔷薇", "暮紫")
internal val swatchColors = listOf(Color(0xff286c77), Color(0xff4a659a), Color(0xffa75870), Color(0xff6f5e9f))
internal val tidePalettes by lazy {
    fun palette(id: String, index: Int, a: Long, s: Long, b: Long, n: Long) = PresetTheme(
        "tide-$id", { Text(swatchNames[index]) }, scheme(false, Color(a), Color(s)), scheme(true, Color(b), Color(n)),
    )
    listOf(
        palette("sea", 0, 0xff236a78, 0xffe5f1f2, 0xff9ad6e1, 0xff203c48),
        palette("mist", 1, 0xff415e9b, 0xffe8effe, 0xffadc6ff, 0xff263652),
        palette("rose", 2, 0xff995369, 0xfffaeaf0, 0xfff9b7ce, 0xff482d3b),
        palette("dusk", 3, 0xff655795, 0xfff0eafb, 0xffd0bdfa, 0xff393050),
    )
}

@Composable
internal fun TideIcon(icon: Glyph, size: Dp = 22.dp, color: Color = LocalContentColor.current,
                      label: String? = null, modifier: Modifier = Modifier) {
    Icon(painterResource(icon.res), label, modifier.size(size), tint = color)
}

@Composable
internal fun TideButton(icon: Glyph, label: String, size: Dp = 22.dp, color: Color = LocalContentColor.current,
                        active: Boolean = false, hit: Dp = 44.dp, longClick: (() -> Unit)? = null,
                        click: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val zoom by animateFloatAsState(if (pressed) .965f else 1f, tween(140), label = label)
    val primary = MaterialTheme.colorScheme.primary
    Box(Modifier.size(hit).graphicsLayer { scaleX = zoom; scaleY = zoom; alpha = if (pressed) .76f else 1f }
        .clip(CircleShape).combinedClickable(interactionSource = interaction, indication = null,
            role = Role.Button, onClick = click, onLongClick = longClick), contentAlignment = Alignment.Center) {
        if (active) Box(Modifier.size(hit - 8.dp).background(primary.copy(alpha = .11f), CircleShape))
        TideIcon(icon, size, if (active) primary else color, label)
    }
}

@Composable
internal fun TideSearch(value: String, hint: String, modifier: Modifier = Modifier, change: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().heightIn(min = 45.dp).background(colors.surfaceContainer, RoundedCornerShape(15.dp))
        .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        TideIcon(Glyph.Search, 19.dp, colors.onSurfaceVariant)
        BasicTextField(value, change, Modifier.weight(1f).semantics { contentDescription = hint },
            singleLine = true, cursorBrush = SolidColor(colors.primary),
            textStyle = lettering(15f).copy(color = colors.onSurface),
            decorationBox = { inner ->
                Box(Modifier.heightIn(min = 43.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(hint, style = lettering(15f), color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            })
        if (value.isNotEmpty()) TideButton(Glyph.Close, "清空搜索", 16.dp, hit = 36.dp) { change("") }
    }
}

@Composable
internal fun TideRow(icon: Glyph?, title: String, trail: String = "", detail: String = "",
                     toggle: Boolean? = null, leading: (@Composable () -> Unit)? = null,
                     action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 55.dp).semantics {
        if (toggle != null) toggleableState = androidx.compose.ui.state.ToggleableState(toggle)
    }.clickable(role = if (toggle == null) Role.Button else Role.Switch, onClick = action)
        .padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (icon != null) TideIcon(icon, 21.dp, colors.primary) else leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = lettering(15.5f), color = colors.onSurface)
            if (detail.isNotBlank()) Text(detail, style = lettering(12.2f), color = colors.onSurfaceVariant)
        }
        if (trail.isNotBlank()) Text(trail, Modifier.widthIn(max = 100.dp), color = colors.onSurfaceVariant,
            style = lettering(13f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (toggle == null) TideIcon(Glyph.Next, 15.dp, colors.outline)
        else Box(Modifier.size(43.dp, 26.dp).background(if (toggle) colors.primary else colors.surfaceContainerHighest,
            CircleShape).padding(3.dp), contentAlignment = if (toggle) Alignment.CenterEnd else Alignment.CenterStart) {
            Box(Modifier.size(20.dp).background(if (toggle) colors.onPrimary else Color.White, CircleShape))
        }
    }
}

@Composable
internal fun TideSheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 27.dp, topEnd = 27.dp),
        containerColor = MaterialTheme.colorScheme.background, dragHandle = null) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 21.dp)
            .padding(top = 9.dp, bottom = 21.dp)) {
            Box(Modifier.align(Alignment.CenterHorizontally).size(35.dp, 4.dp)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .17f), CircleShape))
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = lettering(18f, 570, tracking = .45f))
                TideButton(Glyph.Close, "关闭", 19.dp, MaterialTheme.colorScheme.onSurfaceVariant, click = close)
            }
            content()
        }
    }
}

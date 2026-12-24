package me.rerere.rikkahub.ui.tide

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.ai.transformers.festivalOf
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.hooks.rememberColorMode
import me.rerere.rikkahub.ui.hooks.rememberSharedPreferenceBoolean
import me.rerere.rikkahub.ui.theme.ColorMode
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import me.rerere.rikkahub.utils.navigateToChatPage
import java.time.*
import java.time.format.DateTimeFormatter
import kotlin.math.*

private data class Glint(val x: Float, val y: Float, val w: Float, val phase: Float)
private val glints = listOf(
    Glint(70f,70f,2f,0f), Glint(76.5f,75.9f,3.5f,1.32f), Glint(62.4f,78.1f,1.8f,2.01f),
    Glint(74.1f,68.5f,1.5f,.3f), Glint(68f,80f,2.2f,2.5f), Glint(7.8f,17.3f,1.9f,1.3f),
    Glint(87.2f,20.1f,2f,2.8f), Glint(30.2f,10f,1.4f,.8f), Glint(11f,38f,2f,4.6f),
    Glint(72.4f,9f,1.4f,2.1f), Glint(45.5f,47f,1.3f,3.4f), Glint(66.5f,39.8f,1.5f,2.8f),
)
private val tideEase = CubicBezierEasing(.25f, .65f, .3f, 1f)
private fun shine(t: Float): Float {
    val x = when { t < .18f -> t / .18f; t < .43f -> (.43f - t) / .25f; else -> 0f }
    return x * x * (3 - 2 * x)
}

@Composable
private fun SeaArt(night: Boolean) {
    val nightFade by animateFloatAsState(if (night) 1f else 0f, tween(550), label = "日落")
    val loop = rememberInfiniteTransition(label = "潮汐")
    val drift = loop.animateFloat(0f, 1f, infiniteRepeatable(tween(3000, easing = FastOutSlowInEasing),
        RepeatMode.Reverse), label = "白帆")
    val time = loop.animateFloat(0f, 1f, infiniteRepeatable(tween(5600, easing = LinearEasing)), label = "星光")
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val w = maxWidth
        val h = maxHeight
        Image(painterResource(R.drawable.tide_morning), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Image(painterResource(R.drawable.tide_evening), null, Modifier.fillMaxSize().graphicsLayer { this.alpha = nightFade },
            contentScale = ContentScale.FillBounds)
        val ship = w * .117f
        val shipH = ship * (188f / 140f)
        Image(painterResource(R.drawable.tide_boat), null, Modifier.offset(w * .329f - ship / 2, h * .7363f - shipH * .946f)
            .size(ship, shipH).graphicsLayer {
                transformOrigin = TransformOrigin(.5f, .9f)
                rotationZ = 1.6f - 3.5f * drift.value
                translationY = (.7f - 2.2f * drift.value).dp.toPx()
            })
        val bird = painterResource(R.drawable.tide_gull)
        val tint = if (night) Color(0xffd1e7f7) else Color(0xff284e59)
        @Composable fun gull(x: Float, y: Float, size: Float, tilt: Float, opacity: Float) {
            Image(bird, null, Modifier.offset(w * x, h * y).size(w * size, h * .05f).rotate(tilt),
                colorFilter = ColorFilter.tint(tint), alpha = opacity)
        }
        gull(.78f, .43f, .054f, -15f, .82f)
        gull(.84f, .40f, .0345f, 11f, .75f)
        gull(.85f, .465f, .0265f, -8f, .65f)
        val star = painterResource(R.drawable.tide_spark)
        glints.forEachIndexed { index, g ->
            Image(star, null, Modifier.offset(w * g.x / 100, h * g.y / 100)
                .size(w * g.w / 100, h * g.w / 100).graphicsLayer {
                    val light = shine((time.value + g.phase / 5.6f) % 1f)
                    this.alpha = if (index >= 5 && !night) .07f else .09f + .87f * light
                    scaleX = .52f + .54f * light
                    scaleY = scaleX
                }, colorFilter = ColorFilter.tint(Color(0xfffff7e1)))
        }
        if (night) Canvas(Modifier.fillMaxSize()) {
            val t = time.value
            val brightness = when {
                t < .5f -> 1f - t * 1.8f
                t < .74f -> .1f
                t < .8f -> .1f + (t - .74f) * 15f
                t < .9f -> .35f + abs(t - .85f) * 13f
                else -> 1f
            }.coerceIn(.1f, 1f)
            val point = Offset(size.width * .194f, size.height * .589f)
            val r = 20.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(Color(0xffffefab), Color(0x99ffbf58), Color(0x20ff9c51),
                Color.Transparent), point, r), radius = r, center = point, alpha = brightness)
            drawCircle(Color(0xfffff3af), 1.3.dp.toPx(), point, alpha = brightness)
        }
    }
}

@Composable
private fun Salutation(metrics: TideMetrics, user: String, night: Boolean, art: Boolean) {
    val now by produceState(LocalDateTime.now()) {
        while (true) { value = LocalDateTime.now(); delay(60_000) }
    }
    val date = now.toLocalDate()
    val ink = if (!art) MaterialTheme.colorScheme.onBackground else if (night) Color(0xffecf4ff) else Color(0xff1c414b)
    val faint = if (!art) MaterialTheme.colorScheme.onSurfaceVariant else if (night) Color(0xffc3d8eb) else Color(0xff3c606b)
    val name = user.trim().replace('\n', ' ')
    val greeting = buildAnnotatedString {
        append(greeting(now.hour, night))
        if (name.isNotEmpty()) {
            append("，")
            withStyle(SpanStyle(fontFamily = tideItalic, fontStyle = FontStyle.Italic, fontWeight = FontWeight(470),
                fontSize = 1.24.em, letterSpacing = (-.02).em)) { append(name) }
        }
    }
    val tiny = metrics.height <= 612
    val gap = when { tiny -> 5; metrics.short -> 7; else -> 12 }
    val y = if (!art) .47f else if (metrics.narrow || tiny) .28f else .29f
    val size = metrics.heading / LocalDensity.current.fontScale.coerceAtLeast(1f).let { max(1f, it / 1.25f) }
    Column(Modifier.fillMaxWidth().offset(y = (metrics.seaHeight * y - .15f * (size * 1.34f + gap + 20)).dp)
        .padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(greeting, style = lettering(size, 510, size * 1.34f, tideSerif, size * .04f), color = ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Spacer(Modifier.height(gap.dp))
        Row(Modifier.widthIn(max = 328.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (metrics.width <= 334 || tiny) 6.dp else 10.dp)) {
            val line = Brush.horizontalGradient(listOf(Color.Transparent, faint.copy(alpha = .45f)))
            val lineSize = if (metrics.width < 335) 12.dp else 25.dp
            Spacer(Modifier.size(lineSize, 1.dp).background(line))
            val label = listOfNotNull(shortDate(date), dayOfWeekLabel(date), festivalOf(date))
            Text(label.joinToString("  ·  "), Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = lettering(if (tiny) 11f else if (metrics.narrow) 12f else 12.5f, 440, tracking = 1.25f), color = faint)
            Spacer(Modifier.size(lineSize, 1.dp).rotate(180f).background(line))
        }
    }
}

@Composable
internal fun TideHome(visible: Boolean, padding: PaddingValues, settings: Settings, wide: Boolean,
                      menu: () -> Unit, preview: () -> Unit, prompt: (@Composable () -> Unit)? = null) {
    val sea by rememberSharedPreferenceBoolean(SEA_VISIBLE, true)
    val resume by rememberSharedPreferenceBoolean(SEA_RECENT, true)
    val night = LocalDarkMode.current
    var mode by rememberColorMode()
    val nav = LocalNavController.current
    val colors = MaterialTheme.colorScheme
    val sky = if (night) Color(0xff111d2b) else Color(0xfff5faf9)
    val ink = if (!sea) colors.onBackground else if (night) Color(0xffecf4ff) else Color(0xff1c414b)
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = padding.calculateBottomPadding()
    BoxWithConstraints(Modifier.fillMaxSize().padding(bottom = bottom)) {
        val w = maxWidth.coerceAtMost(520.dp)
        val h = (maxHeight - status).coerceAtLeast(0.dp)
        val metrics = TideMetrics(w.value, h.value + if (h.value < 570f) 117 else 123)
        val density = LocalDensity.current
        val tallText = density.fontScale.coerceIn(1f, 2.4f)
        val height = (metrics.seaHeight + 120 * (tallText - 1)).dp
        val expanded = metrics.copy(height = metrics.height + 120 * (tallText - 1))
        androidx.compose.animation.AnimatedVisibility(visible = visible,
            enter = fadeIn(tween(260)), exit = fadeOut(tween(440, easing = tideEase)) +
                slideOutVertically(tween(440, easing = tideEase)) { -with(density) { (height * .36f).roundToPx() } }) {
            val chats = if (resume) recentEntries(settings.assistantId) else emptyList()
            var pending by remember(settings.assistantId) { mutableStateOf<kotlin.uuid.Uuid?>(null) }
            LaunchedEffect(pending, visible) {
                if (!visible) return@LaunchedEffect
                val id = pending ?: return@LaunchedEffect
                delay(295)
                navigateToChatPage(nav, id)
            }
            Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.fillMaxWidth().height(status).background(if (sea) sky else colors.background))
                Column(Modifier.padding(top = status).width(w).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    Box(Modifier.fillMaxWidth().height(height).clipToBounds()) {
                        androidx.compose.animation.AnimatedVisibility(visible = pending == null,
                            exit = fadeOut(tween(440, easing = tideEase)) + slideOutVertically(tween(440, easing = tideEase)) { -it * 36 / 100 }) {
                            Box(Modifier.fillMaxSize()) {
                                if (sea) {
                                    SeaArt(night)
                                    val fade = if (night) Color(0xff101922) else Color(0xfffbfcfc)
                                    if (colors.background != fade) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                                        0f to Color.Transparent, .8f to Color.Transparent, 1f to colors.background)))
                                }
                                Salutation(if (tallText > 1f) expanded else metrics, settings.displaySetting.userNickname, night, sea)
                            }
                        }
                        Row(Modifier.fillMaxWidth().height(if (metrics.short) 56.dp else 62.dp)
                            .padding(horizontal = if (metrics.narrow) 8.dp else 13.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (!wide) TideButton(Glyph.Menu, "打开会话列表", 24.dp, ink, click = menu)
                            Text("Inkwell", Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = preview)
                                .padding(horizontal = 5.dp).widthIn(max = w * .4f), maxLines = 1,
                                style = lettering(28f, 470, 40f, tideItalic, -1.1f), color = ink)
                            Spacer(Modifier.weight(1f))
                            TideButton(if (night) Glyph.Sun else Glyph.Moon, if (night) "切换到浅色" else "切换到深色", color = ink) {
                                mode = if (night) ColorMode.LIGHT else ColorMode.DARK
                            }
                            TideButton(Glyph.Theme, "主题与美化", 23.dp, ink) { nav.navigate(Screen.SettingDisplayTheme) }
                        }
                    }
                    Column(Modifier.fillMaxWidth().heightIn(min = (h - height).coerceAtLeast(0.dp))
                        .padding(horizontal = metrics.gutter.dp).padding(bottom = 9.dp), verticalArrangement = Arrangement.Center) {
                        if (resume) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("继续聊", Modifier.weight(1f), style = lettering(16f, 580, tracking = .8f))
                                Row(Modifier.heightIn(min = 44.dp).clickable(onClick = menu),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text("全部会话", color = colors.onSurfaceVariant, style = lettering(13f))
                                    TideIcon(Glyph.Next, 15.dp, colors.onSurfaceVariant)
                                }
                            }
                            if (!metrics.short) Spacer(Modifier.height(4.dp))
                            chats.forEachIndexed { i, entry ->
                                if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp), thickness = .7.dp)
                                TideHistoryRow(entry.chat, entry.text, Modifier.heightIn(min = metrics.recentHeight.dp)
                                    .clickable(enabled = pending == null && visible) { pending = entry.chat.id }, small = metrics.short)
                            }
                            if (chats.isEmpty()) Text("还没有对话，写下第一句话吧。", Modifier.padding(vertical = 17.dp),
                                style = lettering(14f), color = colors.onSurfaceVariant)
                        } else TextButton(onClick = menu, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                            TideIcon(Glyph.Menu, 17.dp); Spacer(Modifier.width(6.dp)); Text("查看会话")
                        }
                        prompt?.invoke()
                    }
                }
            }
        }
    }
}

@Composable
internal fun TideHistoryRow(chat: Conversation, preview: String, modifier: Modifier = Modifier,
                            drawer: Boolean = false, selected: Boolean = false, loading: Boolean = false,
                            small: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val title = chat.title.ifBlank { "新聊天" }
    val pic: Int = remember(title, chat.id) {
        when {
            title.contains("平安夜") || title.contains("圣诞") -> R.drawable.tide_snow
            title.contains('书') || title.contains("阅读") -> R.drawable.tide_books
            title.contains('海') -> R.drawable.tide_surf
            else -> listOf(R.drawable.tide_surf, R.drawable.tide_snow, R.drawable.tide_books)[chat.id.hashCode().mod(3)]
        }
    }
    val stamp = chat.updateAt.atZone(ZoneId.systemDefault())
    val pattern = if (drawer || stamp.toLocalDate() == LocalDate.now()) "HH:mm" else "M/d"
    Row(modifier.fillMaxWidth().heightIn(min = if (drawer) 64.dp else 60.dp).padding(horizontal = if (drawer) 3.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (drawer) 11.dp else 13.dp)) {
        Image(painterResource(pic), null, Modifier.size(when { drawer -> 37.dp; small -> 39.dp; else -> 43.dp })
            .clip(RoundedCornerShape(if (drawer) 13.dp else 15.dp)))
        Column(Modifier.weight(1f).padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, Modifier.weight(1f), style = lettering(if (drawer) 14f else 15.3f, 540, tracking = .18f),
                    color = if (selected) colors.primary else colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (loading) Box(Modifier.size(6.dp).background(colors.primary, CircleShape))
                Text(stamp.format(DateTimeFormatter.ofPattern(pattern)), style = lettering(11.5f), color = colors.onSurfaceVariant)
            }
            Text(preview, style = lettering(if (drawer) 12f else 13f), color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

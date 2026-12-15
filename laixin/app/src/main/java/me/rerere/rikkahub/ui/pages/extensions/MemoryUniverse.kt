/* 来信 · OrangeChat / RikkaHub · AGPL v3 */
package me.rerere.rikkahub.ui.pages.extensions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.service.OmbreBrainService.Bucket
import me.rerere.rikkahub.data.service.OmbreBrainService.Network

/**
 * 记忆星河，全屏。
 * 画面里没有标题栏、没有切换标签——只有银河本体、记忆星，和记忆之间的关联线。
 */
@Composable
internal fun MemoryUniverse(
    buckets: List<Bucket>,
    network: Network?,
    animate: Boolean,
    onClose: () -> Unit,
) {
    var model by remember { mutableStateOf<GalaxyModel?>(null) }
    var picked by remember(buckets) { mutableStateOf(-1) }
    var view by remember { mutableStateOf<GalaxyView?>(null) }
    val density = LocalDensity.current.density

    LaunchedEffect(buckets, network) {
        model = null
        model = withContext(Dispatchers.Default) { GalaxyModel.build(buckets, network) }
    }
    LaunchedEffect(model) {
        val m = model ?: return@LaunchedEffect
        view?.camera?.autoRotate = animate
        if (picked >= m.stars.size) picked = -1
    }
    LaunchedEffect(picked) {
        view?.camera?.picked = picked
    }

    val stars = model?.stars.orEmpty()
    val star = stars.getOrNull(picked)
    // 这一颗的关联：谁和它连在一起
    val related = remember(picked, model) {
        val m = model ?: return@remember emptyList<MemStar>()
        if (picked < 0) return@remember emptyList<MemStar>()
        m.links.asSequence()
            .filter { it.a == picked || it.b == picked }
            .sortedByDescending { it.weight }
            .map { if (it.a == picked) it.b else it.a }
            .distinct()
            .mapNotNull { m.stars.getOrNull(it) }
            .take(4)
            .toList()
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF000005))) {
        AndroidView(
            factory = { ctx -> GalaxyView(ctx).also { view = it; it.setDensity(density) } },
            update = { v -> v.setDensity(density); v.model = model },
            modifier = Modifier.fillMaxSize(),
        )
        if (model == null) {
            Text("正在凝聚星河…", color = Color.White.copy(alpha = .65f), style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.Center))
        }
        // 手势全部在一个指针循环里：拖动转、上下俯仰、双指缩放、轻点选记忆。
        // 分成两个叠加的 pointerInput 会互相吃掉事件，缩放和平移就都失灵了。
        Box(
            Modifier.fillMaxSize().pointerInput(model) {
                val m0 = model
                awaitEachGesture {
                    val densityNow = density
                    val down = awaitFirstDown(requireUnconsumed = true)
                    val w = size.width / densityNow
                    val h = size.height / densityNow
                    var moved = false
                    var tapX = down.position.x
                    var tapY = down.position.y
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed == 0) break
                        val cam = view?.camera
                        if (cam != null) {
                            if (pressed >= 2) {
                                val z = event.calculateZoom()
                                if (z != 1f && z > 0f) { cam.zoom(z); moved = true }
                            }
                            val pan = event.calculatePan()
                            if (pan.getDistance() > 0.6f) {
                                cam.yaw(pan.x)
                                cam.pitch(pan.y)
                                moved = true
                            }
                        }
                        event.changes.forEach { it.consume() }
                    }
                    if (!moved) {
                        val cam = view?.camera ?: return@awaitEachGesture
                        val mm = m0 ?: return@awaitEachGesture
                        val hit = cam.pick(mm, tapX / densityNow, tapY / densityNow, w, h, 30f)
                        picked = if (hit == picked) -1 else hit
                    }
                }
            }
        )
        // 收起
        Box(
            Modifier.align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 20.dp, start = 16.dp)
                .clip(CircleShape).background(Color.White.copy(alpha = .10f)).clickable(onClick = onClose)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text("收起", color = Color.White.copy(alpha = .92f), fontSize = 13.sp)
        }
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .62f))))
                .padding(start = 22.dp, end = 22.dp, bottom = 30.dp, top = 56.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (star != null) {
                Text(star.title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(
                        star.created.takeIf(String::isNotBlank),
                        star.domain.takeIf(String::isNotBlank),
                        if (star.pinned) "核心准则" else null,
                        if (related.isNotEmpty()) "${related.size} 条关联" else null,
                    ).joinToString(" · "),
                    color = Color.White.copy(alpha = .80f), fontSize = 12.sp,
                )
                Text(star.content, color = Color.White.copy(alpha = .66f), fontSize = 12.sp,
                    maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
                if (related.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        related.forEach { other ->
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = .09f))
                                    .clickable { picked = stars.indexOfFirst { it.id == other.id } }
                                    .padding(horizontal = 10.dp, vertical = 5.dp).widthIn(max = 170.dp),
                            ) {
                                Text(other.title, color = Color.White.copy(alpha = .86f), fontSize = 11.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            } else {
                Text("记忆星河", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Medium)
                Text(
                    "${stars.size} 颗记忆 · ${model?.links?.size ?: 0} 条关联 · 越新越靠星核，越旧越往臂梢淡去",
                    color = Color.White.copy(alpha = .72f), fontSize = 12.sp,
                )
                Text("拖动旋转 · 上下俯仰 · 双指缩放 · 点一颗记忆看它的关联",
                    color = Color.White.copy(alpha = .45f), fontSize = 11.sp)
            }
        }
    }
}

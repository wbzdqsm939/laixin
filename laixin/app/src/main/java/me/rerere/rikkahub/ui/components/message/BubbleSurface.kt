package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.ui.components.ui.toComposeColor
import me.rerere.rikkahub.ui.context.LocalDisplaySettings
import me.rerere.rikkahub.ui.theme.BubbleLibrary
import me.rerere.rikkahub.ui.theme.BubbleShape
import me.rerere.rikkahub.ui.theme.LocalStyleTokens

/** Both text and voice use this renderer. Role, not clickability, selects the bubble. */
@Composable
internal fun BubbleSurface(
    user: Boolean,
    onClick: (() -> Unit)? = null,
    display: DisplaySetting = LocalDisplaySettings.current,
    content: @Composable () -> Unit,
) {
    val layout = LocalStyleTokens.current.framework
    val spec = BubbleLibrary.resolve(display.bubbleStyleId, if (user) layout.userBubble else layout.assistantBubble)
    val image = if (user) display.userBubbleImagePath else display.assistantBubbleImagePath
    val hasImage = image.isNotBlank() && java.io.File(image).isFile
    val colors = MaterialTheme.colorScheme
    val fill = if (user) display.userBubbleColor?.toComposeColor() ?: colors.secondaryContainer
        else display.assistantBubbleColor?.toComposeColor() ?: colors.surfaceContainerHigh
    val alpha = (1f - display.chatBubbleTransparency / 100f).coerceIn(0f, 1f)
    val radius = display.bubbleCornerRadius.takeIf { it.isFinite() && it >= 0f && it != 16f } ?: spec.defaultCorner
    val corner = radius.dp
    val tip = minOf(radius, spec.narrowCorner ?: radius).dp
    val shape = RoundedCornerShape(corner, corner, if (user) tip else corner, if (user) corner else tip)
    val width = LocalConfiguration.current.screenWidthDp
    val frame = if (spec.maxWidthFraction < 1f) {
        Modifier.widthIn(max = (width.dp - if (width <= 365) 36.dp else 44.dp).coerceAtLeast(100.dp) * spec.maxWidthFraction)
    } else Modifier.animateContentSize()
    val padding = PaddingValues(spec.horizontalPadding.dp, spec.topPadding.dp, spec.horizontalPadding.dp, spec.bottomPadding.dp)
    if (!hasImage && spec.shape == BubbleShape.ROUNDED && spec.tintSlots.isEmpty()) {
        Surface(onClick = onClick ?: {}, modifier = frame, shape = shape, color = fill.copy(alpha = alpha)) {
            Column(Modifier.padding(padding)) { content() }
        }
        return
    }
    Box(frame.clip(shape).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)) {
        if (hasImage) AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize())
        if (!hasImage || display.bubbleImageOverlayEnabled) Box(Modifier.matchParentSize().background(fill.copy(alpha = alpha)))
        if (spec.id == BubbleLibrary.petal.id) {
            val petal = display.bubbleTints["${spec.id}.0"]?.toComposeColor() ?: colors.primary
            val leaf = display.bubbleTints["${spec.id}.1"]?.toComposeColor() ?: colors.tertiary
            Canvas(Modifier.matchParentSize()) {
                val cx = if (user) size.width - 19.dp.toPx() else 19.dp.toPx()
                val cy = size.height - 14.dp.toPx()
                val direction = if (user) -1 else 1
                drawLine(leaf, Offset(cx, cy), Offset(cx + direction * 11.dp.toPx(), cy + 3.dp.toPx()), 1.dp.toPx(), alpha = alpha)
                drawCircle(leaf, 2.dp.toPx(), Offset(cx + direction * 9.dp.toPx(), cy), alpha)
                repeat(5) { i ->
                    val angle = i * 2.0 * Math.PI / 5
                    drawCircle(petal, 2.9.dp.toPx(), Offset(cx + kotlin.math.cos(angle).toFloat() * 4.dp.toPx(),
                        cy + kotlin.math.sin(angle).toFloat() * 4.dp.toPx()), alpha * .79f)
                }
                // Fixed highlight stays independent of the two colour masks.
                drawCircle(Color.White, 1.7.dp.toPx(), Offset(cx, cy), alpha)
            }
        }
        Column(Modifier.padding(padding)) { content() }
    }
}

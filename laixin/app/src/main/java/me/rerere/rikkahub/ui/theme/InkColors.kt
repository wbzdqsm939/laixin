/*
 * 来信 Inkwell
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 「简约」风格的中性色板：浅色是浅灰底 + 白卡片 + 墨黑文字，
 * 深色是墨黑底 + 深灰卡片 + 暖白文字。只保留一个低饱和的靛蓝作为点缀色。
 */
fun inkLightColorScheme(): ColorScheme = lightColorScheme(
    primary = Color(0xFF141417),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEDEDF2),
    onPrimaryContainer = Color(0xFF141417),
    inversePrimary = Color(0xFFE4E4EA),
    secondary = Color(0xFF6C6C78),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE6E6EB),
    onSecondaryContainer = Color(0xFF2A2A31),
    tertiary = Color(0xFF625BC7),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFECEAFF),
    onTertiaryContainer = Color(0xFF201A6B),
    error = Color(0xFFBA303B),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFE8E8),
    onErrorContainer = Color(0xFF7A1216),
    background = Color(0xFFF4F4F6),
    onBackground = Color(0xFF141417),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF141417),
    surfaceVariant = Color(0xFFF0F0F3),
    onSurfaceVariant = Color(0xFF63636D),
    surfaceTint = Color(0xFF141417),
    inverseSurface = Color(0xFF1C1C1F),
    inverseOnSurface = Color(0xFFF5F5F7),
    outline = Color(0xFF878791),
    outlineVariant = Color(0xFFEAEAF0),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFECECF0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFAFC),
    surfaceContainer = Color(0xFFF7F7F9),
    surfaceContainerHigh = Color(0xFFF2F2F5),
    surfaceContainerHighest = Color(0xFFEDEDF1),
)

fun inkDarkColorScheme(): ColorScheme = darkColorScheme(
    primary = Color(0xFFF5F5F7),
    onPrimary = Color(0xFF111113),
    primaryContainer = Color(0xFF2A2A31),
    onPrimaryContainer = Color(0xFFF0F0F4),
    inversePrimary = Color(0xFF2A2A31),
    secondary = Color(0xFF9A9AA5),
    onSecondary = Color(0xFF111113),
    secondaryContainer = Color(0xFF2A2A31),
    onSecondaryContainer = Color(0xFFE4E4EA),
    tertiary = Color(0xFFA7A1FF),
    onTertiary = Color(0xFF1B1560),
    tertiaryContainer = Color(0xFF2C2766),
    onTertiaryContainer = Color(0xFFE6E3FF),
    error = Color(0xFFFF6B6E),
    onError = Color(0xFF3B0A0B),
    errorContainer = Color(0xFF3D1416),
    onErrorContainer = Color(0xFFFFDAD9),
    background = Color(0xFF0E0E10),
    onBackground = Color(0xFFF5F5F7),
    surface = Color(0xFF1A1A1E),
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF232328),
    onSurfaceVariant = Color(0xFF9A9AA5),
    surfaceTint = Color(0xFFF5F5F7),
    inverseSurface = Color(0xFFE8E8EC),
    inverseOnSurface = Color(0xFF1C1C1F),
    outline = Color(0xFF777780),
    outlineVariant = Color(0xFF2A2A30),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF232328),
    surfaceDim = Color(0xFF0E0E10),
    surfaceContainerLowest = Color(0xFF0A0A0C),
    surfaceContainerLow = Color(0xFF16161A),
    surfaceContainer = Color(0xFF1C1C20),
    surfaceContainerHigh = Color(0xFF232327),
    surfaceContainerHighest = Color(0xFF2B2B31),
)

val InkShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

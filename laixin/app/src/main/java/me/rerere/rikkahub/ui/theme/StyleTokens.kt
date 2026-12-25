/*
 * 来信 Inkwell · 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */
package me.rerere.rikkahub.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography as MaterialTypography
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 新风格在此注册。组件消费语义属性，不判断风格名；色板留给主题设置单独选择。 */
internal data class StyleTokens(
    val typography: MaterialTypography,
    val shapes: Shapes,
    val pageGutter: Dp,
    val sectionGap: Dp,
    val groupCorner: Dp,
    val innerCorner: Dp,
    val rowGap: Dp,
    val chatGutter: Dp,
    val messageGap: Dp,
    val drawerGutter: Dp,
    val inputCorner: Dp,
    val actionPanelGap: Dp,

    val tonalNavigation: Boolean,
    val expressiveHeadings: Boolean,
    val framework: StyleFramework,
) {
    val layeredInput get() = framework.isLayeredInput
    val composerShape = RoundedCornerShape(inputCorner)
    val panelShape = RoundedCornerShape(groupCorner)
}

private val minimal by lazy {
    StyleTokens(
        typography = Typography, shapes = InkShapes,
        pageGutter = 16.dp, sectionGap = 16.dp,
        groupCorner = 18.dp, innerCorner = 0.dp, rowGap = 0.dp,
        chatGutter = 14.dp, messageGap = 18.dp, drawerGutter = 12.dp,
        inputCorner = 22.dp, actionPanelGap = 6.dp,
        tonalNavigation = false, expressiveHeadings = false,
        framework = UiStyle.MINIMAL.framework,
    )
}
private val classic by lazy {
    StyleTokens(
        typography = MaterialTypography(), shapes = Shapes(),
        pageGutter = 12.dp, sectionGap = 20.dp,
        groupCorner = 22.dp, innerCorner = 5.dp, rowGap = 2.dp,
        chatGutter = 8.dp, messageGap = 12.dp, drawerGutter = 8.dp,
        inputCorner = 28.dp, actionPanelGap = 12.dp,
        tonalNavigation = true, expressiveHeadings = true,
        framework = UiStyle.CLASSIC.framework,
    )
}

private val coastal by lazy {
    minimal.copy(
        typography = me.rerere.rikkahub.ui.tide.tideTypography,
        pageGutter = 19.dp, sectionGap = 12.dp, groupCorner = 19.dp,
        chatGutter = 14.dp, messageGap = 26.dp, drawerGutter = 15.dp,
        inputCorner = 23.dp, actionPanelGap = 8.dp, framework = UiStyle.TIDE.framework,
    )
}

internal val UiStyle.tokens: StyleTokens
    get() = when (this) {
        UiStyle.MINIMAL -> minimal
        UiStyle.CLASSIC -> classic
        UiStyle.TIDE -> coastal
    }

internal val LocalStyleTokens = staticCompositionLocalOf { UiStyle.MINIMAL.tokens }

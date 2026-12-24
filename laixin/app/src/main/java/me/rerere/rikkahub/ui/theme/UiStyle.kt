/*
 * 来信 Inkwell · 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */
package me.rerere.rikkahub.ui.theme

/** 存储稳定的 id，不存枚举序号。界面风格和用户的配色、壁纸各自独立。 */
enum class UiStyle(val id: String, val label: String, val description: String) {
    MINIMAL("minimal", "简约", "轻盈留白，平整的输入框和列表"),
    CLASSIC("classic", "经典", "圆润分组，层次分明的输入框"),
    TIDE("tide", "潮汐", "新对话看海，聊天时专心读字"),
    ;

    companion object {
        fun fromId(id: String?): UiStyle = entries.firstOrNull { it.id == id } ?: MINIMAL
    }
}

internal const val NEUTRAL_PALETTE = "ink-neutral"

internal data class AppearanceSelection(val style: UiStyle, val palette: String, val dynamic: Boolean)

/** 旧版默认动态取色时写入的占位色是 sakura。保留手动启用的色板和自定义色板。 */
internal fun resolveAppearance(styleId: String?, paletteId: String?, dynamic: Boolean?): AppearanceSelection {
    val oldDefault = styleId == null && dynamic != false && paletteId == "sakura"
    return AppearanceSelection(
        style = UiStyle.fromId(styleId),
        palette = paletteId?.takeUnless { it.isBlank() || oldDefault } ?: NEUTRAL_PALETTE,
        dynamic = styleId != null && dynamic == true,
    )
}

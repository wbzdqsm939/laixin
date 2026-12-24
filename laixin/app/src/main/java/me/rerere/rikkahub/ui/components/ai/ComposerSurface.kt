package me.rerere.rikkahub.ui.components.ai

internal enum class ComposerSurface { PAPER, CUSTOM, PICTURE, BLUR }

/** 同一时间只让一个图层负责输入框底色。隐藏列表时没有可采样的模糊源。 */
internal fun composerSurface(
    tide: Boolean, hasBlurSource: Boolean, blur: Boolean, picture: Boolean, customColor: Boolean,
): ComposerSurface = when {
    picture -> ComposerSurface.PICTURE
    blur && (!tide || hasBlurSource) -> ComposerSurface.BLUR
    customColor -> ComposerSurface.CUSTOM
    else -> ComposerSurface.PAPER
}

/* 来信 · Inkwell | 独立的风格能力与气泡渲染注册。 */
package me.rerere.rikkahub.ui.theme

/** 布局、功能入口和外观分层。新增风格必须显式选择模板，而不是复制功能实现。 */
internal enum class StyleLayout { MINIMAL, CLASSIC, COASTAL }
internal enum class ComposerLayout { FLAT, LAYERED, COASTAL }
internal enum class ActionPanelLayout { LIST, GRID_WITH_MORE }
internal enum class MessageActionLayout { STANDARD, COMPACT }
internal enum class SettingsLayout { CARDS, ROWS }
internal enum class BubbleShape { ROUNDED, TIDE }

internal data class BubbleSpec(
    val id: String,
    val title: String,
    val shape: BubbleShape,
    val defaultCorner: Float,
    val horizontalPadding: Float,
    val topPadding: Float,
    val bottomPadding: Float,
    val narrowCorner: Float? = null,
    val maxWidthFraction: Float = 1f,
    val tintSlots: List<String> = emptyList(),
)

internal object BubbleLibrary {
    val rounded = BubbleSpec("rounded", "圆角", BubbleShape.ROUNDED, 16f, 8f, 8f, 8f)
    val tide = BubbleSpec("tide", "潮汐", BubbleShape.TIDE, 21f, 15f, 11f, 12f, 6f, .86f)
    val petal = BubbleSpec("petal", "花信", BubbleShape.ROUNDED, 19f, 14f, 11f, 29f,
        tintSlots = listOf("花瓣", "叶片"))
    val entries = listOf(rounded, tide, petal)
    fun resolve(id: String?, fallback: BubbleSpec): BubbleSpec = entries.firstOrNull { it.id == id } ?: fallback
}

internal data class StyleFramework(
    val id: String,
    val layout: StyleLayout,
    val composer: ComposerLayout,
    val actions: ActionPanelLayout,
    val messageActions: MessageActionLayout,
    val settings: SettingsLayout,
    val userBubble: BubbleSpec,
    val assistantBubble: BubbleSpec,
    val useCoastalPaletteWhenNeutral: Boolean = false,
    val keepsDrafts: Boolean = false,
    val hasIllustratedHome: Boolean = false,
    val hasFolderOverview: Boolean = false,
    val readingLayout: Boolean = false,
    val toolPins: List<String> = emptyList(),
    val actionOrder: List<String> = emptyList(),
) {
    val isCoastal: Boolean get() = layout == StyleLayout.COASTAL
    val isLayeredInput: Boolean get() = composer == ComposerLayout.LAYERED
    val usesCoastalComposer: Boolean get() = composer == ComposerLayout.COASTAL
}

internal object StyleRegistry {
    private val minimal = StyleFramework(
        id = "minimal", layout = StyleLayout.MINIMAL, composer = ComposerLayout.FLAT,
        actions = ActionPanelLayout.LIST, messageActions = MessageActionLayout.STANDARD,
        settings = SettingsLayout.CARDS, userBubble = BubbleLibrary.rounded, assistantBubble = BubbleLibrary.rounded,
    )
    private val classic = minimal.copy(
        id = "classic", layout = StyleLayout.CLASSIC, composer = ComposerLayout.LAYERED,
    )
    private val tide = minimal.copy(
        id = "tide", layout = StyleLayout.COASTAL, composer = ComposerLayout.COASTAL,
        actions = ActionPanelLayout.GRID_WITH_MORE, messageActions = MessageActionLayout.COMPACT,
        settings = SettingsLayout.ROWS, userBubble = BubbleLibrary.tide,
        useCoastalPaletteWhenNeutral = true, keepsDrafts = true,
        hasIllustratedHome = true, hasFolderOverview = true, readingLayout = true,
        toolPins = listOf("image", "file", "voice", "call", "long_chat", "work", "model", "appearance"),
        actionOrder = listOf("select", "quote", "draft", "favorite", "speak", "translate", "retry",
            "edit", "share", "fork", "web"),
    )
    private val entries = listOf(minimal, classic, tide).associateBy { it.id }.also { registry ->
        check(registry.keys == UiStyle.entries.map { it.id }.toSet())
    }
    fun resolve(id: String?): StyleFramework = entries[id] ?: minimal
    fun resolve(style: UiStyle): StyleFramework = resolve(style.id)
}

internal val UiStyle.framework: StyleFramework get() = StyleRegistry.resolve(this)

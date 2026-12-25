package me.rerere.rikkahub.ui.theme

/** A layout may promote or reorder an entry, but cannot create it, grant access or lose it. */
internal data class Feature<T>(val id: String, val content: T, val available: Boolean = true)

internal data class FeaturePlan<T>(val primary: List<Feature<T>>, val remaining: List<Feature<T>>) {
    val ordered get() = primary + remaining
}

internal class FeatureCatalog<T>(entries: List<Feature<T>>) {
    private val enabled = linkedMapOf<String, Feature<T>>()
    init {
        val seen = hashSetOf<String>()
        for (entry in entries) {
            require(entry.id.isNotBlank() && seen.add(entry.id)) { "Missing or duplicate feature id: ${entry.id}" }
            if (entry.available) enabled[entry.id] = entry
        }
    }

    operator fun get(id: String): T? = enabled[id]?.content

    fun arrange(preferred: List<String> = emptyList()): FeaturePlan<T> {
        val rest = LinkedHashMap(enabled)
        val first = preferred.mapNotNull { rest.remove(it) }
        return FeaturePlan(first, rest.values.toList())
    }
}

internal fun <T> FeatureCatalog<T>.tools(style: StyleFramework): FeaturePlan<T> {
    if (style.actions == ActionPanelLayout.LIST) return arrange()
    val pins = style.toolPins.map { if (it == "voice" && this["voice"] == null) "camera" else it }
    return arrange(pins)
}

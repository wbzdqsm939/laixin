package me.rerere.rikkahub.ui.tide

/** 只在当前进程保留普通文字草稿；不存磁盘、附件、编辑状态、作品指令或模型配置。 */
internal class TideDrafts(private val capacity: Int = 20) {
    data class Draft(val text: String, val quote: String?)
    private val values = linkedMapOf<Pair<String, String>, Draft>()

    @Synchronized fun save(owner: String, chat: String, text: String, quote: String?) {
        val key = owner to chat
        values.remove(key)
        if (text.length > 65536 || text.isEmpty() && quote == null || capacity <= 0) return
        values[key] = Draft(text, quote)
        while (values.size > capacity) values.remove(values.keys.first())
    }

    @Synchronized fun take(owner: String, chat: String) = values.remove(owner to chat)
    @Synchronized fun forget(chat: String) { values.keys.removeAll { it.second == chat } }
}

internal val tideDrafts = TideDrafts()

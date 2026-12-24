package me.rerere.rikkahub.ui.pages.artifact

/** 每次实际渲染绑定一个实例。回调按实例身份匹配，而不是按 URL 或相同的源码匹配。仅主线程使用。 */
internal class PreviewBinding<T : Any> {
    var current: T? = null
        private set
    var ready: Boolean = false
        private set

    fun attach(view: T) {
        current = view
        ready = false
    }

    fun owns(view: T): Boolean = current === view

    fun finished(view: T) {
        if (owns(view)) ready = true
    }

    fun detach(view: T): Boolean {
        if (!owns(view)) return false
        current = null
        ready = false
        return true
    }
}

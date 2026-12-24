package me.rerere.rikkahub.ui.pages.artifact

import me.rerere.rikkahub.data.artifact.extractWebWorks
import me.rerere.rikkahub.data.artifact.previewDocument
import org.junit.Assert.*
import org.junit.Test

class PreviewBindingTest {
    // 相同文档不代表同一个网页实例。
    private data class Page(val html: String)

    @Test fun staleCallbackAfterFullscreenDoesNotClaimNewView() {
        val binding = PreviewBinding<Page>()
        val small = Page("<p>海</p>")
        val full = small.copy()
        binding.attach(small)
        assertTrue(binding.detach(small))
        binding.attach(full)
        binding.finished(small)
        assertFalse(binding.ready)
        assertFalse(binding.detach(small))
        assertSame(full, binding.current)
        binding.finished(full)
        assertTrue(binding.ready)
    }

    @Test fun sourceClosesPreviewAndLateFinishIsIgnored() {
        val binding = PreviewBinding<Page>()
        val first = Page("<p>甲</p>")
        binding.attach(first)
        binding.finished(first)
        assertTrue(binding.ready)
        binding.detach(first)
        binding.finished(first)
        assertFalse(binding.ready)
        assertFalse(binding.owns(first))
        assertFalse(binding.detach(first))
        assertNull(binding.current)
    }

    @Test fun repeatedFastRerunsAndOutOfOrderResults() {
        val binding = PreviewBinding<Page>()
        var previous = Page("one")
        binding.attach(previous)
        repeat(1000) {
            val next = Page(if (it % 3 == 0) "two" else "one")
            binding.attach(next)
            assertFalse(binding.ready)
            binding.finished(previous)
            assertFalse(binding.ready)
            binding.finished(next)
            assertTrue(binding.ready)
            assertFalse(binding.detach(previous))
            assertSame(next, binding.current)
            previous = next
        }
        assertTrue(binding.detach(previous))
        assertNull(binding.current)
    }

    @Test fun independentSurfacesNeverInvalidateEachOther() {
        val inline = PreviewBinding<Any>()
        val full = PreviewBinding<Any>()
        val a = Any(); val b = Any()
        inline.attach(a); full.attach(b)
        full.finished(b)
        inline.detach(a)
        assertTrue(full.ready)
        assertFalse(full.detach(a))
    }

    @Test fun incompleteFenceWaitsAndClosingDoesNotModifySource() {
        val code = "<h1>海</h1>\n<button>切换</button>"
        val message = "下面是网页\n```html\n$code\n"
        assertTrue(extractWebWorks(message).second.isEmpty())
        val (text, pages) = extractWebWorks(message + "```")
        assertEquals("下面是网页", text)
        assertEquals(listOf(code), pages)
        assertTrue(previewDocument(pages.single()).endsWith(code))
        assertEquals(code, pages.single())
    }

    @Test fun offlinePolicyStillAppliedToBothHtmlAndSvg() {
        for (source in listOf("<html></html>", "<svg></svg>")) {
            val doc = previewDocument(source)
            for (rule in listOf("connect-src 'none'", "frame-src 'none'", "base-uri 'none'", "form-action 'none'")) {
                assertTrue(rule, doc.contains(rule))
            }
            assertTrue(doc.indexOf("Content-Security-Policy") < doc.indexOf(source))
        }
    }
}

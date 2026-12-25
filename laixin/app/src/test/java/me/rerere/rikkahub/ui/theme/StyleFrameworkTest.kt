package me.rerere.rikkahub.ui.theme

import org.junit.Assert.*
import org.junit.Test

class StyleFrameworkTest {
    @Test fun everyStyleResolvesWithoutChangingStoredIds() {
        UiStyle.entries.forEach { assertEquals(it.id, it.framework.id) }
        assertEquals(UiStyle.MINIMAL.framework, StyleRegistry.resolve("removed"))
        assertTrue(UiStyle.CLASSIC.framework.isLayeredInput)
        assertTrue(UiStyle.TIDE.framework.keepsDrafts)
    }

    @Test fun newToolIsReachableOnceWithoutEditingAnyStyle() {
        var calls = 0
        val added = Feature<() -> Unit>("new_tool", { calls++ })
        val registry = FeatureCatalog(listOf(added, Feature("image", {}), Feature("restricted", {}, false)))
        UiStyle.entries.forEach { style ->
            val plan = registry.tools(style.framework)
            assertEquals(2, plan.ordered.size)
            plan.remaining.single { it.id == "new_tool" }.content.invoke()
            assertNull(registry["restricted"])
        }
        assertEquals(UiStyle.entries.size, calls)
    }

    @Test fun pinsCannotGrantOrRepeatActions() {
        val plan = FeatureCatalog(listOf(Feature("one", 1), Feature("off", 2, false), Feature("new", 3)))
            .arrange(listOf("off", "one", "one", "missing"))
        assertEquals(listOf(1, 3), plan.ordered.map { it.content })
    }

    @Test(expected = IllegalArgumentException::class) fun repeatedIdIsRejected() {
        FeatureCatalog(listOf(Feature("same", 1), Feature("same", 2)))
    }

    @Test fun cameraFallbackAndVoiceStayMutuallyExclusiveInGrid() {
        for (voice in listOf(true, false)) {
            val catalog = FeatureCatalog(listOf(Feature("camera", 1), Feature("voice", 2, voice)))
            val plan = catalog.tools(UiStyle.TIDE.framework)
            assertEquals(if (voice) "voice" else "camera", plan.primary.single().id)
            assertEquals(1, plan.ordered.count { it.id == "camera" })
        }
    }

    @Test fun bubbleMixAndReturnToFollow() {
        for (style in UiStyle.entries) {
            val fallback = style.framework.userBubble
            assertSame(fallback, BubbleLibrary.resolve(null, fallback))
            assertSame(fallback, BubbleLibrary.resolve("removed", fallback))
            for (design in BubbleLibrary.entries) assertSame(design, BubbleLibrary.resolve(design.id, fallback))
        }
        assertEquals(2, BubbleLibrary.petal.tintSlots.size)
        assertTrue(BubbleLibrary.petal.bottomPadding > BubbleLibrary.rounded.bottomPadding)
        assertSame(BubbleLibrary.tide, UiStyle.TIDE.framework.userBubble)
        assertSame(BubbleLibrary.rounded, UiStyle.TIDE.framework.assistantBubble)
    }
}

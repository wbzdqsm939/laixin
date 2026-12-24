package me.rerere.rikkahub.ui.components.ai

import org.junit.Assert.*
import org.junit.Test

class ComposerSurfaceTest {
    @Test fun emptyTideHomeCannotSampleDetachedChatList() {
        for (blur in listOf(true, false)) {
            assertEquals(ComposerSurface.PAPER, composerSurface(true, false, blur, false, false))
            assertEquals(ComposerSurface.CUSTOM, composerSurface(true, false, blur, false, true))
        }
    }

    @Test fun blurCanResumeAfterConversationBecomesVisible() {
        val values = listOf(false, true, false, true).map { composerSurface(true, it, true, false, false) }
        assertEquals(listOf(ComposerSurface.PAPER, ComposerSurface.BLUR, ComposerSurface.PAPER, ComposerSurface.BLUR), values)
    }

    @Test fun explicitBackgroundImageDoesNotStackOverBlur() {
        for (flags in 0..15) {
            assertEquals(ComposerSurface.PICTURE, composerSurface(flags and 1 != 0, flags and 2 != 0,
                flags and 4 != 0, picture = true, customColor = flags and 8 != 0))
        }
    }

    @Test fun otherStylesKeepPaperCustomColorAndBlur() {
        assertEquals(ComposerSurface.PAPER, composerSurface(false, true, false, false, false))
        assertEquals(ComposerSurface.CUSTOM, composerSurface(false, true, false, false, true))
        assertEquals(ComposerSurface.BLUR, composerSurface(false, true, true, false, false))
    }
}

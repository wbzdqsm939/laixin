package me.rerere.rikkahub.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    @Test fun newInstallHasNeutralStyleWithoutWallpaperColors() {
        val value = resolveAppearance(null, null, null)
        assertEquals(UiStyle.MINIMAL, value.style)
        assertEquals(NEUTRAL_PALETTE, value.palette)
        assertFalse(value.dynamic)
    }

    @Test fun oldAutomaticDefaultIsNotTreatedAsAnExplicitPinkPalette() {
        val value = resolveAppearance(null, "sakura", true)
        assertFalse(value.dynamic)
        assertEquals(NEUTRAL_PALETTE, value.palette)
        assertEquals("sakura", resolveAppearance(null, "sakura", false).palette)
    }

    @Test fun unknownStyleFallsBackWithoutLosingCustomPalette() {
        val value = resolveAppearance("future-style", "my-palette", false)
        assertEquals(UiStyle.MINIMAL, value.style)
        assertEquals("my-palette", value.palette)
    }

    @Test fun oldCustomAndPearlPalettesSurviveMigration() {
        for (palette in listOf("custom-id", "pearltide", "ocean")) {
            assertEquals(palette, resolveAppearance(null, palette, false).palette)
        }
    }

    @Test fun storedStylesHaveStableUniqueIdsAndDoNotReplaceColorChoices() {
        assertEquals(UiStyle.entries.size, UiStyle.entries.map { it.id }.distinct().size)
        for (style in UiStyle.entries) {
            val value = resolveAppearance(style.id, "sakura", true)
            assertTrue(value.dynamic)
            assertEquals(style, value.style)
            assertEquals("sakura", value.palette)
            assertEquals(value, resolveAppearance(value.style.id, value.palette, value.dynamic))
        }
    }
}

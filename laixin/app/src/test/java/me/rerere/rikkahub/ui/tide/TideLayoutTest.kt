package me.rerere.rikkahub.ui.tide

import java.time.LocalDate
import me.rerere.rikkahub.ui.theme.UiStyle
import me.rerere.rikkahub.ui.theme.resolveAppearance
import org.junit.Assert.*
import org.junit.Test

class TideLayoutTest {
    @Test fun registeredWithoutChangingDefault() {
        assertEquals(listOf("minimal", "classic", "tide"), UiStyle.entries.map { it.id })
        assertEquals(UiStyle.MINIMAL, UiStyle.fromId(null))
        assertEquals(UiStyle.TIDE, UiStyle.fromId("tide"))
        assertEquals("潮汐", UiStyle.TIDE.label)
    }
    @Test fun palettesAndDynamicFlagSurvive() {
        for (id in listOf("tide-sea", "tide-rose", "tide-mist", "tide-dusk", "my-id", "pearltide")) {
            for (dynamic in listOf(true, false)) for (style in UiStyle.entries) {
                val p = resolveAppearance(style.id, id, dynamic)
                assertEquals(id, p.palette)
                assertEquals(style, p.style)
                assertEquals(dynamic, p.dynamic)
            }
        }
    }
    @Test fun onReferencePhone() {
        val p = TideMetrics(351f, 747f)
        assertEquals(412f, p.seaHeight, .01f)
        assertEquals(18, p.gutter)
        assertEquals(12, p.dock)
        assertEquals(30.186f, p.heading, .01f)
        assertEquals(66.86f, p.recentHeight, .02f)
    }
    @Test fun posterPhone() {
        val p = TideMetrics(375f, 800f)
        assertEquals(457.5f, p.seaHeight, .01f)
        assertEquals(22, p.gutter)
        assertEquals(14, p.dock)
        assertEquals(32.25f, p.heading, .01f)
    }
    @Test fun narrowKeyboardAndLargeScreen() {
        for (w in listOf(240, 280, 320, 334, 351, 365, 375, 393, 432, 480, 520, 800)) {
            for (h in listOf(235, 347, 568, 612, 613, 665, 689, 690, 747, 784, 812, 1080)) {
                val p = TideMetrics(w.toFloat(), h.toFloat())
                assertTrue(p.seaHeight in 278f..535f)
                assertTrue(p.heading in 23f..36f)
                assertTrue(p.recentHeight in 60f..82f)
                assertTrue(p.gutter * 2 < w / 3)
            }
        }
    }
    @Test fun localGreetingAndCalendar() {
        val eve = LocalDate.of(2026,12,24)
        assertEquals("12 月 24 日", shortDate(eve))
        assertEquals("星期四", dayOfWeekLabel(eve))
        assertEquals("星期日", dayOfWeekLabel(eve.plusDays(3)))
        assertEquals("晚上好", greeting(15, true))
        assertEquals("早上好", greeting(8, false))
        assertEquals("中午好", greeting(12, false))
        assertEquals("下午好", greeting(15, false))
        assertEquals("晚上好", greeting(23, false))
    }
    @Test fun hiddenMessagesAndControls() {
        assertEquals("", previewLine("  [SKIP] \n"))
        assertEquals("", previewLine("请勿显示[主动消息上下文]"))
        assertEquals("", previewLine("a".repeat(809) + "[主动消息上下文]"))
        assertEquals("海边的 旧书店", previewLine(" \t海边的 \n 旧书店 "))
        assertEquals(127, previewLine("x".repeat(127) + "🍎").length)
    }
    @Test fun onlySameRecipientGetsDraft() {
        val drafts = TideDrafts()
        drafts.save("first", "chat", "草稿", "引用")
        assertNull(drafts.take("second", "chat"))
        assertNull(drafts.take("first", "other"))
        assertEquals(TideDrafts.Draft("草稿", "引用"), drafts.take("first", "chat"))
        assertNull(drafts.take("first", "chat"))
    }
    @Test fun boundedDraftsAndDeletion() {
        val drafts = TideDrafts(2)
        for (i in 1..3) drafts.save("u", "$i", "一句", null)
        assertNull(drafts.take("u", "1"))
        drafts.forget("2")
        assertNull(drafts.take("u", "2"))
        drafts.save("u", "3", "", null)
        assertNull(drafts.take("u", "3"))
        drafts.save("u", "4", "a".repeat(65537), null)
        assertNull(drafts.take("u", "4"))
    }
}

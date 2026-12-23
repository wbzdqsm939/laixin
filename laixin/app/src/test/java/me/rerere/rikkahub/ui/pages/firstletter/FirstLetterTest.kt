package me.rerere.rikkahub.ui.pages.firstletter

import android.content.SharedPreferences
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class FirstLetterTest {
    private val disk = mutableMapOf<String, Any>()
    private var canWrite = true

    /** 只模拟文件边界，登记、继续、跳过和跨实例判断走产品代码。 */
    private fun open(): FirstLetterStore {
        val pending = mutableMapOf<String, Any>()
        val editor = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { self, method, args ->
            when (method.name) {
                "putBoolean", "putString" -> {
                    pending[args[0] as String] = args[1]
                    self
                }
                "commit" -> {
                    if (canWrite) disk.putAll(pending)
                    canWrite
                }
                else -> error(method.name)
            }
        }
        val prefs = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "edit" -> editor
                "contains" -> disk.containsKey(args[0])
                "getBoolean", "getString" -> disk[args[0]] ?: args[1]
                else -> error(method.name)
            }
        }
        return FirstLetterStore(prefs as SharedPreferences)
    }

    @Test fun existingUserWithNoKeysDoesNotGetLetterAfterUpdate() {
        assertFalse(open().shouldShow())
        assertTrue(disk.isEmpty())
    }

    @Test fun previousAcceptanceIsNotANewUser() {
        open().beginIfNew(123)
        assertFalse(open().shouldShow())
        assertFalse(open().finish(emptyList()))
        assertTrue(disk.isEmpty())
    }

    @Test fun interruptedFirstVisitStillNeedsTheLetter() {
        val store = open()
        assertFalse(store.shouldShow())
        store.beginIfNew(0)
        assertTrue(store.shouldShow())
        assertTrue(open().shouldShow())
        assertEquals(mapOf("completed_v1" to false), disk)
        assertFalse(open().wasSkipped())
    }

    @Test fun continuePersistsCanonicalIdsAcrossLaunches() {
        open().beginIfNew(0)
        assertTrue(open().finish(parseLetterInterests("[\"work\",\"learning\"]")!!))
        assertEquals("[\"learning\",\"work\"]", open().savedSelectionJson())
        assertFalse(open().wasSkipped())
        assertFalse(open().shouldShow())
    }

    @Test fun skippedIsTerminalButDistinctFromChoosing() {
        open().beginIfNew(0)
        assertTrue(open().finish(emptyList()))
        open().beginIfNew(0)
        assertFalse(open().shouldShow())
        assertEquals("[]", open().savedSelectionJson())
        assertTrue(open().wasSkipped())
    }

    @Test fun duplicateCallbacksCannotOverwriteTheFirstDecision() {
        val one = open()
        one.beginIfNew(0)
        val two = open()
        one.finish(listOf(LetterInterest.WORK))
        two.finish(emptyList())
        assertFalse(open().wasSkipped())
        assertEquals("[\"work\"]", open().savedSelectionJson())
    }

    @Test fun invalidOrEmptyContinueCannotBecomeAnImplicitSkip() {
        for (input in listOf("", "[]", "{}", "[null]", "[1]", "[\"daily\",\"daily\"]", "[\"work\",\"fake\"]", " ".repeat(140))) {
            assertNull(input, parseLetterInterests(input))
        }
    }

    @Test fun allFifteenNonemptyCombinationsWorkInAnyOrder() {
        for (bits in 1..15) {
            val expected = LetterInterest.entries.filterIndexed { i, _ -> bits and (1 shl i) != 0 }
            val json = expected.reversed().joinToString(prefix = "[", postfix = "]") { "\"${it.id}\"" }
            assertEquals(expected, parseLetterInterests(json))
        }
    }

    @Test fun unsuccessfulCommitIsReportedToUi() {
        open().beginIfNew(0)
        canWrite = false
        assertFalse(open().finish(listOf(LetterInterest.DAILY)))
        assertTrue(open().shouldShow())
    }

    @Test fun nativeAndWebReaderShareFourRealPages() {
        val encoded = firstLetterPagesJson()
        val pages = Json.decodeFromString<List<FirstLetterPage>>(encoded)
        assertEquals(FirstLetterContent.pages, pages)
        assertEquals(4, pages.size)
        assertTrue(pages.all { it.title.isNotBlank() && it.paragraphs.size >= 2 })
        assertFalse(listOf("占位", "示例文字", "发布前替换", "这里放置").any { it in encoded })
    }
}

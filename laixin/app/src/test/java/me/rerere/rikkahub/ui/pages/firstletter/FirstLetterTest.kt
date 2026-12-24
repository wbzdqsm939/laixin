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
        assertFalse(open().finish(emptyList(), accepted = true))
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
        assertTrue(open().finish(parseLetterInterests("[\"work\",\"learning\"]")!!, accepted = true))
        assertEquals("[\"learning\",\"work\"]", open().savedSelectionJson())
        assertFalse(open().wasSkipped())
        assertFalse(open().shouldShow())
    }

    @Test fun skippedIsTerminalButDistinctFromChoosing() {
        open().beginIfNew(0)
        assertTrue(open().finish(emptyList(), accepted = true))
        open().beginIfNew(0)
        assertFalse(open().shouldShow())
        assertEquals("[]", open().savedSelectionJson())
        assertTrue(open().wasSkipped())
    }

    @Test fun duplicateCallbacksCannotOverwriteTheFirstDecision() {
        val one = open()
        one.beginIfNew(0)
        val two = open()
        one.finish(listOf(LetterInterest.WORK), true)
        two.finish(emptyList(), accepted = true)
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
        assertFalse(open().finish(listOf(LetterInterest.DAILY), true))
        assertTrue(open().shouldShow())
    }

    @Test fun nativeAndWebReaderShareFourRealPages() {
        val docs = listOf("用户协议", "隐私政策", "免责声明").map { LetterDocument(it, "开头\n\n${it.repeat(750)}\n结尾") }
        val source = FirstLetterContent.pages(docs)
        val encoded = firstLetterPagesJson(source)
        val pages = Json.decodeFromString<List<FirstLetterPage>>(encoded)
        assertEquals(source, pages)
        assertEquals(4, pages.size)
        assertTrue(pages.all { it.title.isNotBlank() && it.paragraphs.isNotEmpty() })
        assertTrue(pages.take(3).all { it.documents.isEmpty() })
        assertEquals(docs, pages[3].documents)
        assertFalse(listOf("占位", "示例文字", "发布前替换", "这里放置").any { it in encoded })
    }

    @Test fun firstInstallGetsTheLetterBeforeAnyWrites() {
        assertTrue(open().needsLetter(false))
        assertTrue(disk.isEmpty())
        assertFalse(open().needsLetter(true))
    }

    @Test fun skipAndContinueCannotBypassTermsEvenIfPending() {
        open().beginIfNew(0)
        assertFalse(open().finish(emptyList(), false))
        assertFalse(open().finish(listOf(LetterInterest.DAILY), false))
        assertEquals(mapOf("completed_v1" to false), disk)
    }

    @Test fun unfinished211StillGetsLetterWhenUpdating() {
        disk["completed_v1"] = false
        assertTrue(open().needsLetter(true))
        assertTrue(open().finish(emptyList(), true))
        assertFalse(open().needsLetter(true))
        assertTrue(open().needsLetter(false))
    }

    @Test fun failedRegistrationIsReportedBeforeConsent() {
        canWrite = false
        assertFalse(open().beginIfNew(0))
        assertTrue(open().needsLetter(false))
        assertTrue(disk.isEmpty())
    }

    @Test fun incompleteLegalTextCannotBePublished() {
        val valid = LetterDocument("标题", "正文")
        assertTrue(runCatching { FirstLetterContent.pages(listOf(valid, valid)) }.isFailure)
        assertTrue(runCatching { FirstLetterContent.pages(listOf(valid, valid, valid.copy(text = " "))) }.isFailure)
    }
}

package com.openpin.protocol.archive

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveAnswererTest {

    private val hits = listOf(
        ArchiveHit("transcript", "s1:final", "s1", "мы решили перенести созвон на четверг", 2.5),
        ArchiveHit("note", "n1", "s2", "купить молоко", 1.0),
    )

    @Test
    fun anEmptyArchiveDoesNotCallTheModel() = runBlocking {
        var called = false
        val answer = ArchiveAnswerer.answer("что решили?", emptyList()) { _, _ ->
            called = true
            "x"
        }
        assertFalse(called)
        assertFalse(answer.grounded)
        assertTrue(answer.text.contains("нет записей"))
    }

    @Test
    fun sendsOnlyTheRetrievedContextAndKeepsCitations() = runBlocking {
        var system = ""
        var user = ""
        val answer = ArchiveAnswerer.answer("когда созвон?", hits) { s, u ->
            system = s
            user = u
            "Созвон перенесли на четверг [session=s1]"
        }
        assertTrue(system.contains("только по предоставленному контексту"))
        assertTrue(user.contains("когда созвон?"))
        assertTrue(user.contains("перенести созвон"))
        assertTrue(user.contains("session=s1"))
        assertFalse(user.contains("посторонний текст"))
        assertEquals(listOf("s1", "s2"), answer.citations)
        assertEquals("Созвон перенесли на четверг [session=s1]", answer.text)
        assertTrue(answer.grounded)
    }

    @Test
    fun providerFailureFallsBackToTheRetrievedRows() = runBlocking {
        val answer = ArchiveAnswerer.answer("когда созвон?", hits) { _, _ ->
            throw IllegalStateException("no network")
        }
        assertFalse(answer.grounded)
        assertNotNull(answer.error)
        assertTrue(answer.text.contains("перенести созвон"))
        assertEquals(listOf("s1", "s2"), answer.citations)
    }

    @Test
    fun anEmptyModelAnswerIsNotPresentedAsGrounded() = runBlocking {
        val answer = ArchiveAnswerer.answer("когда созвон?", hits) { _, _ -> "   " }
        assertFalse(answer.grounded)
        assertTrue(answer.text.contains("перенести созвон"))
    }

    @Test
    fun callerStringsDriveTheVoiceAnswerLanguage() = runBlocking {
        var system = ""
        val strings = ArchiveAnswerStrings(
            systemPrompt = "EN SYSTEM",
            noHits = "no hits",
            emptyAnswerReason = "empty",
            failure = { reason, excerpt -> "failed: $reason\n$excerpt" },
        )
        val answer = ArchiveAnswerer.answer("when?", hits, strings) { s, _ ->
            system = s
            "Friday [session=s1]"
        }
        assertEquals("EN SYSTEM", system)
        assertTrue(answer.grounded)
        assertEquals(listOf("s1", "s2"), answer.citations)

        val empty = ArchiveAnswerer.answer("when?", emptyList(), strings) { _, _ -> "x" }
        assertEquals("no hits", empty.text)
    }
}

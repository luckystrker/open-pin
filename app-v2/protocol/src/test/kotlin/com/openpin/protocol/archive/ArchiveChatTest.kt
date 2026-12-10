package com.openpin.protocol.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveChatTest {

    private fun hit(kind: String, sessionId: String?, text: String, rank: Double) =
        ArchiveHit(kind, "$kind:1", sessionId, text, rank)

    @Test
    fun `citations are distinct and ordered by rank`() {
        val hits = listOf(
            hit("transcript", "b", "launch moved to Friday", 9.0),
            hit("card", "a", "launch on Friday", 5.0),
            hit("task", "b", "send mockups", 4.0),
            hit("memory", null, "launch owner is Anna", 3.0),
        )
        val request = ArchiveChat.build("When is the launch?", hits, emptyList(), "English")
        assertEquals(listOf("b", "a"), request.citations)
    }

    @Test
    fun `history is bounded by turn count`() {
        val history = (0 until 20).map { "user" to "message $it" }
        val bounded = ArchiveChat.boundedHistory(history, turns = 4, maxChars = 10_000)
        assertEquals(4, bounded.size)
        assertEquals("message 16", bounded.first().second)
        assertEquals("message 19", bounded.last().second)
    }

    @Test
    fun `history is bounded by characters`() {
        val history = listOf("user" to "a".repeat(500), "assistant" to "b".repeat(500))
        val bounded = ArchiveChat.boundedHistory(history, turns = 6, maxChars = 600)
        assertTrue(bounded.sumOf { it.second.length } <= 600)
        assertEquals(listOf("user", "assistant"), bounded.map { it.first })
    }

    @Test
    fun `prompt names the language and includes only retrieved context`() {
        val hits = listOf(hit("transcript", "s1", "launch is Friday", 2.0))
        val request = ArchiveChat.build(
            "When is the launch?",
            hits,
            listOf("user" to "hello", "assistant" to "hi"),
            "Russian",
        )
        assertTrue(request.system.contains("Russian"))
        assertTrue(request.user.contains("launch is Friday"))
        assertTrue(request.user.contains("Recent conversation:"))
        assertTrue(request.user.contains("When is the launch?"))
    }

    @Test
    fun `no hits gives no citations and no fabricated context`() {
        val request = ArchiveChat.build("Who owns the launch?", emptyList(), emptyList(), "English")
        assertEquals(emptyList<String>(), request.citations)
        assertFalse(request.user.contains("Archive context:\n["))
        assertTrue(request.user.contains("Archive context:"))
    }
}

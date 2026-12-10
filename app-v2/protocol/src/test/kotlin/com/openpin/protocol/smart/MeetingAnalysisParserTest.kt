package com.openpin.protocol.smart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeetingAnalysisParserTest {

    @Test
    fun parsesFencedJson() {
        val raw = """
            ```json
            {
              "title": "Launch v2",
              "tldr": "Release is set for Dec 18.",
              "keyPoints": ["Release Dec 18", "iOS waits"],
              "decisions": ["Ship Android first"],
              "openQuestions": ["Billing?"],
              "topics": ["launch"],
              "tasks": [
                {"text": "Anna: final mockups", "owner": "Anna", "dueText": "Friday", "dueDate": "2026-12-11"}
              ],
              "memories": [
                {"text": "Anna brings mockups by Friday", "kind": "promise", "remindAt": "2026-12-10"}
              ]
            }
            ```
        """.trimIndent()
        val result = MeetingAnalysisParser.parse(raw)
        assertEquals("Launch v2", result.title)
        assertEquals(2, result.keyPoints.size)
        assertEquals(1, result.tasks.size)
        assertEquals("Anna", result.tasks[0].owner)
        assertNotNull(result.tasks[0].dueAtMs)
        assertEquals("promise", result.memories[0].kind)
        assertNotNull(result.memories[0].remindAtMs)
    }

    @Test
    fun acceptsSnakeCaseAndNestedAnalysis() {
        val raw = """
            {"analysis":{"title":"Walk","tldr":"A promise.","key_points":["one"],
            "open_questions":[],
            "tasks":[{"text":"Send draft"}],
            "memories":[{"text":"Send the pricing draft","kind":"promise"}]}}
        """.trimIndent()
        val result = MeetingAnalysisParser.parse(raw)
        assertEquals("Walk", result.title)
        assertEquals(1, result.keyPoints.size)
        assertEquals(1, result.tasks.size)
        assertEquals(1, result.memories.size)
    }

    @Test(expected = SmartParseException::class)
    fun rejectsEmptyAnalysis() {
        MeetingAnalysisParser.parse("""{"title":"Nothing"}""")
    }

    @Test
    fun acceptsMemoryOnlyAnalysis() {
        val result = MeetingAnalysisParser.parse(
            """{"title":"Promise","memories":[{"text":"Bring the book","kind":"promise"}]}"""
        )
        assertEquals(1, result.memories.size)
        assertEquals("promise", result.memories[0].kind)
    }

    @Test
    fun acceptsOpenQuestionOnlyAnalysis() {
        val result = MeetingAnalysisParser.parse(
            """{"title":"Open","openQuestions":["Who owns billing?"]}"""
        )
        assertEquals(1, result.openQuestions.size)
    }

    @Test(expected = SmartParseException::class)
    fun rejectsBadJson() {
        MeetingAnalysisParser.parse("{")
    }

    @Test
    fun parsesDailyDigest() {
        val result = DailyDigestParser.parse(
            """{"headline":"Launch day","summary":"Release is set. Billing is open.",
               "highlights":["Release Dec 18"],"open_tasks":["Check billing"]}"""
        )
        assertEquals("Launch day", result.headline)
        assertEquals(1, result.highlights.size)
        assertEquals(1, result.openTasks.size)
        assertTrue(result.summary.contains("Release"))
    }
}

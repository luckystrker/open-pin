package com.openpin.protocol.smart

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Prompt contracts for the two structured AI jobs. The model must return one
 * JSON object; the parser is tolerant about fences, not about invented facts.
 */
object SmartPrompts {

    fun analysisSystem(language: String): String = """
        You are the memory editor for open-pin, a local-first conversation archive.
        Read one transcript and return ONE valid JSON object. No markdown, no prose.

        Rules:
        - Use only facts, decisions, tasks and promises present in the transcript.
        - Do not invent participants, dates, numbers or action items.
        - A task is something a person explicitly agreed or was asked to do.
        - A promise is a commitment made by a person.
        - A fact is a durable piece of information worth remembering.
        - Keep every string short and concrete.
        - Write all human-readable values in $language.
        - If a field has no evidence, return an empty array or an empty string.

        JSON shape:
        {
          "title": "short recording title, max 70 chars",
          "tldr": "1-2 sentences",
          "keyPoints": ["..."],
          "decisions": ["..."],
          "openQuestions": ["..."],
          "topics": ["..."],
          "tasks": [
            {"text": "...", "owner": "name or empty", "dueText": "human date or empty", "dueDate": "YYYY-MM-DD or empty"}
          ],
          "memories": [
            {"text": "...", "kind": "fact|promise|decision|idea|contact|date", "remindAt": "YYYY-MM-DD or empty"}
          ]
        }
    """.trimIndent()

    fun analysisUser(transcript: String, startedAtMs: Long, language: String): String {
        val date = runCatching {
            Instant.ofEpochMilli(startedAtMs)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US))
        }.getOrDefault("unknown")
        return "Recording date: $date\nResponse language: $language\n\nTranscript:\n$transcript"
    }

    fun digestSystem(language: String): String = """
        You are the day editor for open-pin, a local-first conversation archive.
        Read the day's recording summaries and return ONE valid JSON object.
        Use only the supplied material. No markdown, no prose.
        Write all human-readable values in $language.

        JSON shape:
        {
          "headline": "one concrete line for the day",
          "summary": "2-3 sentences: what mattered, what is still open",
          "highlights": ["..."],
          "openTasks": ["..."]
        }
    """.trimIndent()

    fun digestUser(dayLabel: String, material: String, language: String): String =
        "Day: $dayLabel\nResponse language: $language\n\nRecordings:\n$material"
}

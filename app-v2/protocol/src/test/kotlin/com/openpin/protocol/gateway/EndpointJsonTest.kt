package com.openpin.protocol.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EndpointJsonTest {

    private val webhook = Endpoint(
        id = "hook-1",
        name = "Настольная лампа",
        type = EndpointType.WEBHOOK,
        enabled = true,
        confirmation = ConfirmationPolicy.APP,
        method = "POST",
        url = "https://example.invalid/hook",
        headers = mapOf("X-Desk" to "1"),
        auth = AuthConfig(
            type = AuthType.BEARER,
            tokenRef = "endpoint:hook-1:token",
        ),
        payloadTemplate = """{"text":"{{utterance}}"}""",
        resultExtract = "$.result",
        timeoutMs = 5000,
        ttsResult = false,
    )

    private val agent = Endpoint(
        id = "agent-1",
        name = "Мой агент",
        type = EndpointType.OPENAI_COMPATIBLE,
        baseUrl = "https://api.example.invalid/v1",
        model = "gpt-4o-mini",
        apiKeyRef = "api_key",
        confirmation = null,
        ttsResult = true,
    )

    @Test
    fun roundTripsEverySafetyRelevantField() {
        val decoded = EndpointJson.decode(EndpointJson.encode(listOf(webhook, agent)))
        assertEquals(listOf(webhook, agent), decoded)
    }

    @Test
    fun aMissingPolicyStaysMissingAndFallsBackToVoice() {
        val decoded = EndpointJson.decode(EndpointJson.encode(listOf(agent))).single()
        assertNull(decoded.confirmation)
        assertEquals(ConfirmationPolicy.VOICE, decoded.effectivePolicy)
    }

    @Test
    fun defaultsAreStableForAMinimalEndpoint() {
        val decoded = EndpointJson.decode(
            """[{"id":"x","type":"webhook","url":"https://example.invalid"}]"""
        ).single()
        assertEquals("", decoded.name)
        assertTrue(decoded.enabled)
        assertEquals("POST", decoded.method)
        assertEquals(ConfirmationPolicy.VOICE, decoded.effectivePolicy)
        assertEquals(8000, decoded.timeoutMs)
        assertTrue(decoded.ttsResult)
    }

    @Test
    fun emptyStorageIsAnEmptyList() {
        assertTrue(EndpointJson.decode("").isEmpty())
    }

    @Test
    fun malformedOrUnsafeValuesAreRejected() {
        for (bad in listOf(
            "not json",
            "{}",
            """[{"type":"webhook"}]""",
            """[{"id":"x","type":"telepathy"}]""",
            """[{"id":"x","type":"webhook","confirmation":"sometimes"}]""",
            """[{"id":"x","type":"webhook","auth":{"type":"magic"}}]""",
        )) {
            try {
                EndpointJson.decode(bad)
                fail("should reject: $bad")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
    }
}

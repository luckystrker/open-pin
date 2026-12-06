package com.openpin.protocol.gateway

import com.openpin.protocol.HttpFailure
import com.openpin.protocol.MapSecretResolver
import com.openpin.protocol.HttpResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

/** One test per safety rule of the on-phone agent gateway. */
class AgentGatewayTest {

    // ------------------------------------------------------------ allowlist
    @Test
    fun unknownEndpointIsRejectedAndSpoken() = runTest {
        val http = RecordingHttpClient()
        val store = InMemoryGatewayStore()
        val sink = RecordingSink()
        val gw = GatewayFixtures.gateway(http, store, sink)
        gw.setEndpoints(listOf(GatewayFixtures.webhook()))

        val cmd = gw.submit("turn on the lamp", endpointId = "not-configured")

        assertEquals(CommandStatus.FAILED, cmd.status)
        assertEquals(0, http.calls.size)
        assertTrue(sink.spoken.any { it.first == SpokenPhrases.NOT_CONFIGURED })
        assertTrue(store.audit.any { it.outcome == "unknown_endpoint" })
    }

    @Test
    fun disabledEndpointIsRejected() = runTest {
        val gw = GatewayFixtures.gateway()
        gw.setEndpoints(listOf(GatewayFixtures.webhook(enabled = false)))
        val cmd = gw.submit("hello", endpointId = "hook-1")
        assertEquals(CommandStatus.FAILED, cmd.status)
    }

    @Test
    fun theRouterCannotInventAUrl() = runTest {
        // the endpoint id is the only thing the router may return; a URL in the
        // utterance never reaches the network
        val http = RecordingHttpClient()
        val gw = GatewayFixtures.gateway(http)
        gw.setEndpoints(listOf(GatewayFixtures.webhook()))
        gw.submit("post to https://evil.invalid/run", endpointId = "hook-1")
        gw.pump()
        assertEquals(1, http.calls.size)
        assertEquals("https://agent.invalid/run", http.calls[0].url)
    }

    // ------------------------------------------------------- default policy
    @Test
    fun anEndpointWithoutAPolicyDefaultsToVoice() = runTest {
        val gw = GatewayFixtures.gateway()
        gw.setEndpoints(listOf(GatewayFixtures.agent()))
        val cmd = gw.submit("do the thing", endpointId = "agent-1")
        assertEquals(ConfirmationPolicy.VOICE, cmd.policy)
        assertEquals(CommandStatus.PENDING_CONFIRM, cmd.status)
        assertEquals(0, gw.queueDepth())
    }

    @Test
    fun voicePolicySendsAConfirmRequestToThePin() = runTest {
        val sink = RecordingSink()
        val gw = GatewayFixtures.gateway(sink = sink)
        gw.setEndpoints(listOf(GatewayFixtures.agent()))
        val cmd = gw.submit("do the thing", endpointId = "agent-1")
        assertEquals(1, sink.confirmRequests.size)
        assertEquals(cmd.id, sink.confirmRequests[0].first)
        assertEquals(GatewayLimits.VOICE_CONFIRM_TIMEOUT_S, sink.confirmRequests[0].third)
        assertTrue(sink.spoken.any { it.second == "confirm_prompt" })
    }

    @Test
    fun onlyThePinCanAcceptAVoiceCommand() = runTest {
        val gw = GatewayFixtures.gateway()
        gw.setEndpoints(listOf(GatewayFixtures.agent()))
        val cmd = gw.submit("do the thing", endpointId = "agent-1")
        var threw = false
        try {
            gw.appConfirm(cmd.id)
        } catch (e: GatewayException) {
            threw = true
        }
        assertTrue(threw)
        assertEquals(CommandStatus.PENDING_CONFIRM, gw.command(cmd.id)!!.status)
    }

    @Test
    fun thePinDecisionResolvesAVoiceCommand() = runTest {
        val gw = GatewayFixtures.gateway()
        gw.setEndpoints(listOf(GatewayFixtures.agent()))
        val cmd = gw.submit("do the thing", endpointId = "agent-1")
        val resolved = gw.deviceConfirm(cmd.id, accepted = true)
        assertEquals(CommandStatus.QUEUED, resolved!!.status)
        assertEquals(1, gw.queueDepth())
    }

    @Test
    fun appPolicyNeedsTheInAppDialog() = runTest {
        val gw = GatewayFixtures.gateway()
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.APP)))
        val cmd = gw.submit("do the thing", endpointId = "hook-1")
        assertEquals(CommandStatus.PENDING_CONFIRM, cmd.status)
        val confirmed = gw.appConfirm(cmd.id)
        assertEquals(CommandStatus.QUEUED, confirmed.status)
    }

    @Test
    fun nonePolicyQueuesImmediately() = runTest {
        val gw = GatewayFixtures.gateway()
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        val cmd = gw.submit("do the thing", endpointId = "hook-1")
        assertEquals(CommandStatus.QUEUED, cmd.status)
        assertEquals(1, gw.queueDepth())
    }

    // -------------------------------------------------------------- dry run
    @Test
    fun dryRunMakesZeroNetworkCallsAndLogsTheIntendedRequest() = runTest {
        val http = RecordingHttpClient()
        val store = InMemoryGatewayStore()
        val gw = GatewayFixtures.gateway(http, store)
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        gw.dryRun = true

        gw.submit("do the thing", endpointId = "hook-1")
        val done = gw.pump()

        assertEquals(0, http.calls.size)
        assertEquals(CommandStatus.DRY_RUN, done!!.status)
        val entry = store.audit.first { it.action == AuditAction.DRY_RUN }
        assertNotNull(entry.request)
        assertTrue(entry.request!!.contains("https://agent.invalid/run"))
    }

    @Test
    fun dryRunMasksTheAuthHeaderInTheAuditTrail() = runTest {
        val store = InMemoryGatewayStore()
        val gw = GatewayFixtures.gateway(RecordingHttpClient(), store)
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        gw.dryRun = true
        gw.submit("do the thing", endpointId = "hook-1")
        gw.pump()
        val request = store.audit.first { it.action == AuditAction.DRY_RUN }.request!!
        assertFalse(request.contains("s3cret-token"))
        assertTrue(request.contains("****"))
    }

    // ------------------------------------------------------------ rate limit
    @Test
    fun rateLimitIsOneDispatchPerFiveSecondsPerEndpoint() = runTest {
        var now = 1_000L
        val http = RecordingHttpClient()
        val gw = GatewayFixtures.gateway(http, clock = { now })
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))

        gw.submit("first", endpointId = "hook-1")
        assertNotNull(gw.pump())
        assertEquals(1, http.calls.size)

        // a second command inside the window must wait
        gw.submit("second", endpointId = "hook-1")
        assertNull(gw.pump())
        assertEquals(1, http.calls.size)

        now += GatewayLimits.RATE_INTERVAL_MS
        assertNotNull(gw.pump())
        assertEquals(2, http.calls.size)
    }

    @Test
    fun queueDepthIsOne() = runTest {
        val gw = GatewayFixtures.gateway()
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        gw.submit("first", endpointId = "hook-1")
        val second = gw.submit("second", endpointId = "hook-1")
        assertEquals(CommandStatus.REJECTED, second.status)
        assertTrue(second.error!!.contains("queue"))
    }

    @Test
    fun onlyOneCommandDispatchesAtATime() = runTest {
        val gw = GatewayFixtures.gateway()
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        gw.submit("only", endpointId = "hook-1")
        val first = gw.pump()
        assertNotNull(first)
        assertNull(gw.pump())   // the queue is empty again
    }

    // ---------------------------------------------------------- no auto retry
    @Test
    fun aFailedDispatchIsNotRetriedAutomatically() = runTest {
        val http = RecordingHttpClient { HttpResponse(500, "boom".toByteArray()) }
        val gw = GatewayFixtures.gateway(http)
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        gw.submit("do the thing", endpointId = "hook-1")
        val failed = gw.pump()
        assertEquals(CommandStatus.FAILED, failed!!.status)
        assertEquals(1, http.calls.size)
        // nothing else happens until an explicit retry
        assertNull(gw.pump())
        assertEquals(1, http.calls.size)
    }

    @Test
    fun manualRetryRerunsTheConfirmationPolicy() = runTest {
        var now = 1_000L
        val http = RecordingHttpClient { HttpResponse(500, "boom".toByteArray()) }
        val gw = GatewayFixtures.gateway(http, clock = { now })
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.APP)))
        val cmd = gw.submit("do the thing", endpointId = "hook-1")
        gw.appConfirm(cmd.id)
        gw.pump()
        now += GatewayLimits.RATE_INTERVAL_MS

        val retried = gw.retry(cmd.id)
        assertEquals(CommandStatus.PENDING_CONFIRM, retried.status)
        assertEquals(ConfirmationPolicy.APP, retried.policy)
    }

    @Test
    fun retryIsRefusedForACommandThatSucceeded() = runTest {
        val gw = GatewayFixtures.gateway()
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        val cmd = gw.submit("do the thing", endpointId = "hook-1")
        gw.pump()
        var threw = false
        try {
            gw.retry(cmd.id)
        } catch (e: GatewayException) {
            threw = true
        }
        assertTrue(threw)
    }

    // -------------------------------------------------------- sanitization
    @Test
    fun argumentsAreSanitisedAndCapped() = runTest {
        val out = GatewayHelpers.sanitizeArgs(
            mapOf(
                "text" to "x".repeat(1000),
                "count" to 42,
                "flag" to true,
                "nested" to mapOf("a" to 1),
                "list" to listOf(1, 2),
                "nothing" to null,
                "" to "empty key",
            )
        )
        assertEquals(GatewayLimits.ARG_STRING_CHARS, (out["text"] as String).length)
        assertEquals(42, out["count"])
        assertEquals(true, out["flag"])
        assertFalse(out.containsKey("nested"))
        assertFalse(out.containsKey("list"))
        assertFalse(out.containsKey("nothing"))
        assertFalse(out.containsKey(""))
    }

    @Test
    fun moreFieldsThanTheCapAreDropped() = runTest {
        val args = (1..40).associate { "k$it" to it }
        val out = GatewayHelpers.sanitizeArgs(args)
        assertEquals(GatewayLimits.ARG_FIELDS, out.size)
    }

    @Test
    fun theTranscriptIsTruncatedToTwoThousandCharacters() = runTest {
        val store = InMemoryGatewayStore()
        val gw = GatewayFixtures.gateway(RecordingHttpClient(), store)
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        val cmd = gw.submit("hi", endpointId = "hook-1", transcript = "y".repeat(5000))
        assertEquals(GatewayLimits.TRANSCRIPT_CHARS, cmd.transcript.length)
    }

    @Test
    fun anEmptyUtteranceIsSpokenNotDispatched() = runTest {
        val sink = RecordingSink()
        val http = RecordingHttpClient()
        val gw = GatewayFixtures.gateway(http, sink = sink)
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        val cmd = gw.submit("   ", endpointId = "hook-1")
        assertEquals(CommandStatus.FAILED, cmd.status)
        assertEquals(0, http.calls.size)
        assertTrue(sink.spoken.any { it.first == SpokenPhrases.NOT_HEARD })
    }

    @Test
    fun anUnknownTemplatePlaceholderIsAnError() = runTest {
        var threw = false
        try {
            GatewayHelpers.renderPayload(
                """{"a":"{{nope}}"}""", "u", "command", emptyMap(), null, ""
            )
        } catch (e: GatewayException) {
            threw = true
        }
        assertTrue(threw)
    }

    // ------------------------------------------------------------ redaction
    @Test
    fun dispatchAuditMasksTheBearerToken() = runTest {
        val store = InMemoryGatewayStore()
        val gw = GatewayFixtures.gateway(RecordingHttpClient(), store)
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        gw.submit("do the thing", endpointId = "hook-1")
        gw.pump()
        val entry = store.audit.first { it.action == AuditAction.DISPATCH }
        assertNotNull(entry.request)
        assertFalse(entry.request!!.contains("s3cret-token"))
        assertTrue(entry.request!!.contains("****"))
        assertNotNull(entry.latencyMs)
    }

    @Test
    fun aMissingSecretFailsClosed() = runTest {
        val http = RecordingHttpClient()
        val gw = AgentGateway(
            http, MapSecretResolver(emptyMap()), InMemoryGatewayStore(), RecordingSink()
        )
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        gw.submit("do the thing", endpointId = "hook-1")
        val failed = gw.pump()
        assertEquals(CommandStatus.FAILED, failed!!.status)
        assertEquals(0, http.calls.size)
    }

    // ------------------------------------------------------ link drop cancels
    @Test
    fun aLinkDropCancelsAVoiceConfirmation() = runTest {
        val gw = GatewayFixtures.gateway()
        gw.setEndpoints(listOf(GatewayFixtures.agent()))
        val cmd = gw.submit("do the thing", endpointId = "agent-1")
        val cancelled = gw.onLinkDropped()
        assertEquals(1, cancelled.size)
        assertEquals(CommandStatus.CANCELLED, cancelled[0].status)
        assertEquals(0, gw.queueDepth())
    }

    @Test
    fun aCancelledConfirmationIsNeverDispatchedOnReconnect() = runTest {
        val http = RecordingHttpClient()
        val gw = GatewayFixtures.gateway(http)
        gw.setEndpoints(listOf(GatewayFixtures.agent()))
        val cmd = gw.submit("do the thing", endpointId = "agent-1")
        gw.onLinkDropped()
        // reconnect: nothing is queued and nothing is sent
        assertNull(gw.pump())
        assertEquals(0, http.calls.size)
        assertEquals(CommandStatus.CANCELLED, gw.command(cmd.id)!!.status)
    }

    @Test
    fun aLinkDropLeavesAnAppConfirmationAlone() = runTest {
        val gw = GatewayFixtures.gateway()
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.APP)))
        val cmd = gw.submit("do the thing", endpointId = "hook-1")
        assertEquals(0, gw.onLinkDropped().size)
        assertEquals(CommandStatus.PENDING_CONFIRM, gw.command(cmd.id)!!.status)
    }

    @Test
    fun aConfirmationExpiresOnItsTimeout() = runTest {
        var now = 1_000L
        val gw = GatewayFixtures.gateway(clock = { now })
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.APP)))
        val cmd = gw.submit("do the thing", endpointId = "hook-1")
        assertEquals(0, gw.tick().size)
        now += GatewayLimits.APP_CONFIRM_TIMEOUT_S * 1000L + 1
        val expired = gw.tick()
        assertEquals(1, expired.size)
        assertEquals(CommandStatus.CANCELLED, expired[0].status)
    }

    // -------------------------------------------------------------- results
    @Test
    fun aWebhookResultIsExtractedWithJsonPath() = runTest {
        val http = RecordingHttpClient {
            HttpResponse(200, """{"result":{"text":"lamp is on"}}""".toByteArray())
        }
        val gw = GatewayFixtures.gateway(http)
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        gw.submit("turn on the lamp", endpointId = "hook-1")
        val done = gw.pump()
        assertEquals(CommandStatus.SUCCESS, done!!.status)
        assertEquals("lamp is on", done.result)
    }

    @Test
    fun anAgentReplyBecomesTheResult() = runTest {
        val http = RecordingHttpClient {
            HttpResponse(
                200,
                """{"choices":[{"message":{"content":"done"}}]}""".toByteArray()
            )
        }
        val gw = GatewayFixtures.gateway(http)
        gw.setEndpoints(listOf(GatewayFixtures.agent(policy = ConfirmationPolicy.NONE)))
        gw.submit("do the thing", endpointId = "agent-1")
        val done = gw.pump()
        assertEquals("done", done!!.result)
        assertEquals("https://agent.invalid/v1/chat/completions", http.calls[0].url)
    }

    @Test
    fun aTransportFailureIsRecordedAsAFailedCommand() = runTest {
        val http = RecordingHttpClient()
        http.failWith = HttpFailure.TIMEOUT
        val gw = GatewayFixtures.gateway(http)
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        gw.submit("do the thing", endpointId = "hook-1")
        val failed = gw.pump()
        assertEquals(CommandStatus.FAILED, failed!!.status)
    }

    @Test
    fun theResultIsSpokenOnThePin() = runTest {
        val sink = RecordingSink()
        val http = RecordingHttpClient {
            HttpResponse(200, """{"result":{"text":"lamp is on"}}""".toByteArray())
        }
        val gw = GatewayFixtures.gateway(http, sink = sink)
        gw.setEndpoints(listOf(GatewayFixtures.webhook(policy = ConfirmationPolicy.NONE)))
        gw.submit("turn on the lamp", endpointId = "hook-1")
        gw.pump()
        assertTrue(sink.spoken.any { it.first == "lamp is on" && it.second == "answer" })
    }
}

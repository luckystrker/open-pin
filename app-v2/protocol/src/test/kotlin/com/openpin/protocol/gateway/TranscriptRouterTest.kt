package com.openpin.protocol.gateway

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TranscriptRouterTest {

    private val lamp = Endpoint(
        id = "lamp",
        name = "Лампа",
        type = EndpointType.WEBHOOK,
        url = "https://example.invalid/lamp",
    )

    private fun router(answer: String) = TranscriptRouter { _, _ -> answer }

    @Test
    fun routesACommandToAnAllowedEndpoint() = runBlocking {
        val decision = router(
            """{"kind":"command","endpoint_id":"lamp","utterance":"включить","args":{"brightness":80}}"""
        ).route("включи лампу", listOf(lamp))
        assertEquals(RouteKind.COMMAND, decision.kind)
        assertEquals("lamp", decision.endpointId)
        assertEquals("включить", decision.utterance)
        assertEquals(80L, decision.args["brightness"])
    }

    @Test
    fun toleratesAMarkdownFenceAroundTheJson() = runBlocking {
        val decision = router(
            "```json\n{\"kind\":\"command\",\"endpoint_id\":\"lamp\",\"utterance\":\"включить\"}\n```"
        ).route("включи лампу", listOf(lamp))
        assertEquals(RouteKind.COMMAND, decision.kind)
    }

    @Test
    fun anInventedEndpointIsDowngradedToANote() = runBlocking {
        val decision = router(
            """{"kind":"command","endpoint_id":"https://evil.invalid","utterance":"выполнить"}"""
        ).route("включи лампу", listOf(lamp))
        assertEquals(RouteKind.NOTE, decision.kind)
        assertNull(decision.endpointId)
    }

    @Test
    fun invalidJsonNeverDispatches() = runBlocking {
        val decision = router("I would call https://evil.invalid/run").route("сделай", listOf(lamp))
        assertEquals(RouteKind.NOTE, decision.kind)
        assertNull(decision.endpointId)
    }

    @Test
    fun questionAndNoteKindsArePreserved() = runBlocking {
        assertEquals(
            RouteKind.QUESTION,
            router("""{"kind":"question"}""").route("что я решил вчера?", listOf(lamp)).kind,
        )
        assertEquals(
            RouteKind.NOTE,
            router("""{"kind":"note"}""").route("купить молоко", listOf(lamp)).kind,
        )
    }

    @Test
    fun noEndpointsMeansNoModelCall() = runBlocking {
        var called = false
        val r = TranscriptRouter { _, _ -> called = true; "{}" }
        val decision = r.route("включи лампу", emptyList())
        assertEquals(RouteKind.NOTE, decision.kind)
        assertEquals(false, called)
    }
}

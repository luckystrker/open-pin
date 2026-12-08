package com.openpin.ui

import com.openpin.protocol.gateway.AuthConfig
import com.openpin.protocol.gateway.AuthType
import com.openpin.protocol.gateway.Command
import com.openpin.protocol.gateway.CommandStatus
import com.openpin.protocol.gateway.ConfirmationPolicy
import com.openpin.protocol.gateway.Endpoint
import com.openpin.protocol.gateway.EndpointType
import com.openpin.protocol.sync.SyncSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The three hub panels render real state, and say so when there is none.
 *
 * These panels were dead before: the flows existed but nothing ever wrote to
 * them, so the gateway panel showed only its checkbox and the sync panel only
 * its button.
 */
class PanelTextTest {

    private fun endpoint(
        id: String,
        policy: ConfirmationPolicy? = null,
        url: String = "https://example.invalid/$id",
    ) = Endpoint(
        id = id,
        type = EndpointType.WEBHOOK,
        confirmation = policy,
        url = url,
        auth = AuthConfig(AuthType.BEARER, tokenRef = "SECRET_REF"),
    )

    private fun command(
        utterance: String,
        endpointId: String?,
        status: CommandStatus,
    ) = Command(
        id = "cmd-1",
        sessionId = "s1",
        endpointId = endpointId,
        utterance = utterance,
        intent = "command",
        argsJson = "{}",
        transcript = "",
        policy = ConfirmationPolicy.APP,
        status = status,
        prompt = "",
    )

    private fun session(id: String, bytes: Long, synced: Boolean = false) = SyncSession(
        sessionId = id,
        codec = "ima-adpcm",
        bytes = bytes,
        durationMs = 1000,
        crc32 = 1L,
        synced = synced,
    )

    @Test
    fun noEndpointsIsStatedNotLeftBlank() {
        assertEquals("no endpoints configured", PanelText.endpoints(emptyList()))
    }

    @Test
    fun everyEndpointIsListedWithItsEffectivePolicyAndUrl() {
        val text = PanelText.endpoints(
            listOf(
                endpoint("home-lamp", ConfirmationPolicy.APP),
                endpoint("notes"),
            )
        )
        val lines = text.lines()
        assertEquals(2, lines.size)
        assertEquals("home-lamp (app) https://example.invalid/home-lamp", lines[0])
        // an endpoint that states no policy falls back to the safe default
        assertEquals("notes (voice) https://example.invalid/notes", lines[1])
    }

    @Test
    fun theSecretReferenceIsNeverRendered() {
        val text = PanelText.endpoints(listOf(endpoint("home-lamp")))
        assertTrue(text.contains("home-lamp"))
        assertTrue(!text.contains("SECRET_REF"))
    }

    @Test
    fun noCommandIsStatedNotLeftBlank() {
        assertEquals("no command yet", PanelText.command(emptyList()))
    }

    @Test
    fun theLastCommandShowsItsStateAndRoute() {
        val text = PanelText.command(
            listOf(
                command("first", "notes", CommandStatus.SUCCESS),
                command("turn on the desk lamp", "home-lamp", CommandStatus.PENDING_CONFIRM),
            )
        )
        assertEquals("pending_confirm: \"turn on the desk lamp\" -> home-lamp", text)
    }

    @Test
    fun aCommandWithoutAnEndpointSaysSo() {
        val text = PanelText.command(listOf(command("hello", null, CommandStatus.REJECTED)))
        assertEquals("rejected: \"hello\" -> no endpoint", text)
    }

    @Test
    fun noStoredSessionsIsStatedNotLeftBlank() {
        assertEquals("no stored sessions", PanelText.sync(emptyList(), null))
    }

    @Test
    fun everyListedSessionIsShownWithItsSizeAndState() {
        val text = PanelText.sync(
            listOf(session("s-1", 480), session("s-2", 96, synced = true)),
            null,
        )
        val lines = text.lines()
        assertEquals(2, lines.size)
        assertEquals("s-1  480 bytes  pending", lines[0])
        assertEquals("s-2  96 bytes  synced", lines[1])
    }

    @Test
    fun transferWithoutAListedSessionStartsOnANewLine() {
        assertEquals("no stored sessions\nfetching s-1 240/480",
            PanelText.sync(emptyList(), Triple("s-1", 240L, 480L)))
    }

    @Test
    fun aTransferInFlightIsAppendedToTheList() {
        val text = PanelText.sync(listOf(session("s-1", 480)), Triple("s-1", 240L, 480L))
        assertTrue(text.startsWith("s-1  480 bytes  pending"))
        assertTrue(text.endsWith("fetching s-1 240/480"))
    }
}

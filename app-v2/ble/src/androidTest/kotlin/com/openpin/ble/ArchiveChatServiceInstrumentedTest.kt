package com.openpin.ble

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openpin.archive.ArchiveRepository
import com.openpin.archive.OpenPinDatabase
import com.openpin.archive.SessionEntity
import com.openpin.protocol.HttpClient
import com.openpin.protocol.HttpRequest
import com.openpin.protocol.HttpResponse
import com.openpin.protocol.cloud.CloudClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * The chat service end to end against a scripted provider and a real Room DB:
 * persisted messages, real citations, no fabrication without archive hits, and
 * chat rows never used as their own retrieval context.
 */
@RunWith(AndroidJUnit4::class)
class ArchiveChatServiceInstrumentedTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val databaseName = "chat-${UUID.randomUUID()}.db"
    private lateinit var db: OpenPinDatabase
    private lateinit var repository: ArchiveRepository
    private lateinit var config: CloudConfigStore
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        context.deleteDatabase(databaseName)
        db = OpenPinDatabase.build(context, databaseName)
        repository = ArchiveRepository(db)
        config = CloudConfigStore(context).apply {
            clear()
            save(
                baseUrl = "https://provider.test/v1",
                apiKey = "test-key",
                chatModel = "gpt-test",
                ttsModel = "tts-1",
                voice = "alloy",
                sttModel = "whisper-1",
            )
        }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        seed("s1", "The launch is Friday. Anna sends the mockups.")
    }

    @After
    fun tearDown() {
        scope.cancel()
        config.clear()
        db.close()
        context.deleteDatabase(databaseName)
    }

    @Test
    fun answerIsPersistedWithCitationsAndChatNeverFeedsItself() = runBlocking {
        val http = FakeHttp(answerBody("The launch is Friday."))
        val service = service(http)

        assertTrue(service.send("When is the launch?"))
        val messages = service.messages.value
        assertEquals(2, messages.size)
        assertEquals("user", messages[0].role)
        assertEquals("assistant", messages[1].role)
        assertEquals(listOf("s1"), messages[1].citations.map { it.sessionId })
        assertEquals(1, http.calls)

        // The user question is itself a chat FTS row. It must not become the
        // sole "archive hit" and let the model answer without recordings.
        assertTrue(service.send("quantum bananas"))
        assertEquals(1, http.calls)
        assertEquals(4, service.messages.value.size)
        assertTrue(
            service.messages.value.last().text.contains(
                context.getString(R.string.chat_no_matches)
            )
        )

        service.clear()
        withTimeout(5_000) { service.messages.first { it.isEmpty() } }
        assertTrue(repository.chatMessages().isEmpty())
    }

    @Test
    fun providerFailureIsPersistedAsANextStep() = runBlocking {
        val service = service(FakeHttp(status = 500))

        assertFalse(service.send("When is the launch?"))
        assertEquals(2, service.messages.value.size)
        assertEquals(
            context.getString(R.string.chat_provider_failed),
            service.messages.value.last().text,
        )
        assertTrue(service.messages.value.last().citations.isEmpty())
    }

    private fun service(http: FakeHttp) = ArchiveChatService(
        archive = repository,
        cloud = CloudClient(http, config) { config.config() },
        config = config,
        language = { "en" },
        strings = BleStrings(context),
        scope = scope,
    )

    private fun seed(id: String, text: String) {
        db.sessionDao().upsert(
            SessionEntity(
                id = id,
                deviceId = null,
                startedAtMs = System.currentTimeMillis() - 60_000,
                endedAtMs = System.currentTimeMillis(),
                mode = "dictation",
                trigger = "button",
                durationMs = 60_000,
                chunks = 1,
                storedOffline = false,
                synced = true,
                transcript = text,
            )
        )
        repository.saveTranscript(id, text, System.currentTimeMillis() - 60_000)
    }

    private fun answerBody(content: String): String =
        """{"choices":[{"message":{"role":"assistant","content":"$content"}}]}"""

    private class FakeHttp(
        private val body: String = "",
        private val status: Int = 200,
    ) : HttpClient {
        var calls = 0

        override suspend fun execute(request: HttpRequest): HttpResponse {
            calls++
            return HttpResponse(status, body.toByteArray(Charsets.UTF_8))
        }
    }
}

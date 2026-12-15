package com.openpin.protocol.sync

import com.openpin.protocol.Op2Envelope
import com.openpin.protocol.Op2Sync
import com.openpin.protocol.Op2Token
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InMemorySyncStore : SyncStore {
    val sessions = LinkedHashMap<String, SyncSession>()
    val payloads = LinkedHashMap<String, java.io.ByteArrayOutputStream>()

    override fun load(sessionId: String): SyncSession? = sessions[sessionId]

    override fun inFlight(): SyncSession? = sessions.values.firstOrNull {
        it.offset > 0 && !it.synced && !it.corrupt
    }

    override fun save(session: SyncSession) {
        sessions[session.sessionId] = session
    }

    override fun appendPayload(sessionId: String, offset: Long, bytes: ByteArray) {
        val out = payloads.getOrPut(sessionId) { java.io.ByteArrayOutputStream() }
        out.write(bytes)
    }

    override fun payload(sessionId: String): ByteArray =
        payloads[sessionId]?.toByteArray() ?: ByteArray(0)

    override fun clearPayload(sessionId: String) {
        payloads.remove(sessionId)
    }

    override fun delete(sessionId: String) {
        sessions.remove(sessionId)
        payloads.remove(sessionId)
    }
}

class RecordingSyncLink : SyncLink {
    val control = ArrayList<String>()
    val resumes = ArrayList<Pair<ByteArray, Long>>()

    override fun sendControl(json: String): Boolean {
        control += json
        return true
    }

    override fun sendResumeRequest(sessionId: ByteArray, offset: Long): Boolean {
        resumes += sessionId to offset
        return true
    }

    fun lastControlType(): String? =
        control.lastOrNull()?.let { Op2Envelope.parse(it).envelope?.type?.wire }
}

class RecordingSyncListener : SyncListener {
    val listed = ArrayList<List<SyncSession>>()
    val progress = ArrayList<Triple<String, Long, Long>>()
    val synced = ArrayList<String>()
    val corrupt = ArrayList<String>()
    val errors = ArrayList<Pair<String, String>>()

    override fun onListed(sessions: List<SyncSession>) {
        listed += sessions
    }

    override fun onProgress(sessionId: String, received: Long, total: Long) {
        progress += Triple(sessionId, received, total)
    }

    override fun onSynced(sessionId: String) {
        synced += sessionId
    }

    override fun onCorrupt(sessionId: String) {
        corrupt += sessionId
    }

    override fun onError(code: String, message: String) {
        errors += code to message
    }
}

class SyncConsumerTest {

    private val sid = "0f9b1a2c-3d4e-5f60-7182-93a4b5c6d7e8"

    private fun sidBytes(): ByteArray = Op2Token.uuidFromString(sid)!!

    private fun payload(size: Int) = ByteArray(size) { (it % 251).toByte() }

    private fun frame(offset: Long, chunk: ByteArray): ByteArray =
        Op2Sync.build(
            Op2Sync.Header(sidBytes(), offset, chunk.size, 0), chunk, 512
        )!!

    private fun session(bytes: Long, crc: Long, offset: Long = 0) = SyncSession(
        sessionId = sid, codec = "ima-adpcm", bytes = bytes,
        durationMs = 1000, crc32 = crc, offset = offset,
    )

    private fun consumer(
        store: InMemorySyncStore = InMemorySyncStore(),
        link: RecordingSyncLink = RecordingSyncLink(),
        listener: RecordingSyncListener = RecordingSyncListener(),
    ) = Triple(SyncConsumer(link, store, listener), store, link)

    @Test
    fun wholeWindowsContinueAndReopenAfterArchiveFailure() {
        val store = InMemorySyncStore()
        val link = RecordingSyncLink()
        val c = SyncConsumer(link, store, object : SyncListener {
            override fun onSynced(sessionId: String) = error("disk full")
        })
        val body = payload(218 * 40)
        store.save(session(body.size.toLong(), Op2Sync.crc32(body)))
        assertTrue(c.startSession(sid))
        repeat(40) { n ->
            val start = n * 218
            c.onBulkFrame(frame(start.toLong(), body.copyOfRange(start, start + 218)))
        }
        assertEquals((0L..32L step 8).map { it * 218 }, link.resumes.map { it.second })
        assertTrue(link.control.isEmpty())
        assertFalse(store.load(sid)!!.synced)
        assertTrue(SyncConsumer(link, store, RecordingSyncListener()).resume())
        assertEquals("delete_session", link.lastControlType())
        assertEquals(5, link.resumes.size)
    }

    @Test
    fun listPagingRequestsTheNextPage() {
        val (c, store, link) = consumer()
        c.requestList()
        assertEquals(1, link.control.size)

        val page1 = Op2Envelope.parse(
            """{"v":2,"type":"offline_list","sessions":[
               {"session_id":"$sid","codec":"ima-adpcm","bytes":100,
                "duration_ms":1000,"crc32":1,"synced":false}],"next":1}"""
        ).envelope!!
        val listed = c.onListReply(page1)
        assertEquals(1, listed.size)
        assertEquals(2, link.control.size)          // the next page was requested
        assertTrue(link.control[1].contains("\"offset\":1"))

        val page2 = Op2Envelope.parse(
            """{"v":2,"type":"offline_list","sessions":[]}"""
        ).envelope!!
        c.onListReply(page2)
        assertEquals(2, link.control.size)          // no `next` -> stop
    }

    @Test
    fun explicitRetryClearsOnlyTheDamagedPartialCopy() {
        val (consumer, store, link) = consumer()
        val body = payload(48)
        store.save(session(48, Op2Sync.crc32(body), 10).copy(failures = 3, corrupt = true))
        store.appendPayload(sid, 0, ByteArray(10))
        assertFalse(consumer.startSession(sid))
        assertTrue(consumer.retryCorrupt(sid))
        assertTrue(store.payload(sid).isEmpty())
        assertEquals(0L, link.resumes.single().second)
        assertFalse(consumer.retryCorrupt(sid))
        assertTrue(link.control.isEmpty())
        assertTrue(consumer.onBulkFrame(frame(0, body)))
        assertTrue(link.control.last().contains("delete_session"))
    }

    @Test
    fun aSessionIsFetchedAndAcknowledged() {
        val (c, store, link) = consumer()
        val body = payload(300)
        store.save(session(body.size.toLong(), Op2Sync.crc32(body)))
        assertTrue(c.startSession(sid))
        assertEquals(1, link.resumes.size)
        assertEquals(0L, link.resumes[0].second)

        assertTrue(c.onBulkFrame(frame(0, body.copyOfRange(0, 200))))
        // the second frame completes the session
        assertTrue(c.onBulkFrame(frame(200, body.copyOfRange(200, 300))))
        assertTrue(link.control.any { it.contains("sync_ack") })
        assertTrue(link.control.any { it.contains("\"crc_ok\":true") })
        assertTrue(link.control.any { it.contains("delete_session") })
    }

    @Test
    fun deleteOnlyHappensAfterASuccessfulAck() {
        val (c, store, link) = consumer()
        val body = payload(120)
        // a wrong whole-session CRC: the payload never matches
        store.save(session(body.size.toLong(), 12345L))
        c.startSession(sid)
        c.onBulkFrame(frame(0, body))
        assertTrue(link.control.any { it.contains("sync_ack") })
        assertTrue(link.control.any { it.contains("\"crc_ok\":false") })
        assertFalse(link.control.any { it.contains("delete_session") })
    }

    @Test
    fun aFrameCrcMismatchReRequestsFromTheLastGoodOffset() {
        val (c, store, link) = consumer()
        val body = payload(200)
        store.save(session(body.size.toLong(), Op2Sync.crc32(body)))
        c.startSession(sid)
        c.onBulkFrame(frame(0, body.copyOfRange(0, 100)))
        val good = store.load(sid)!!.offset
        assertEquals(100L, good)

        val bad = frame(100, body.copyOfRange(100, 200))
        bad[Op2Sync.HEADER_BYTES + 3] = (bad[Op2Sync.HEADER_BYTES + 3] + 1).toByte()
        assertFalse(c.onBulkFrame(bad))
        assertEquals(2, link.resumes.size)
        assertEquals(good, link.resumes[1].second)
    }

    @Test
    fun threeFailuresMarkTheSessionCorrupt() {
        val listener = RecordingSyncListener()
        val store = InMemorySyncStore()
        val link = RecordingSyncLink()
        val c = SyncConsumer(link, store, listener)
        val body = payload(100)
        store.save(session(body.size.toLong(), 999L))   // a CRC that never matches
        c.startSession(sid)
        repeat(3) { c.onBulkFrame(frame(0, body)) }
        assertTrue(store.load(sid)!!.corrupt)
        assertEquals(listOf(sid), listener.corrupt)
        // one resume to start plus two re-requests; the third failure stops
        assertEquals(3, link.resumes.size)
        assertFalse(link.control.any { it.contains("delete_session") })
    }

    @Test
    fun aDisconnectResumesFromThePersistedOffset() {
        val (c, store, link) = consumer()
        val body = payload(300)
        store.save(session(body.size.toLong(), Op2Sync.crc32(body)))
        c.startSession(sid)
        c.onBulkFrame(frame(0, body.copyOfRange(0, 120)))
        c.onDisconnect()

        // a new consumer instance, as after a process restart
        val link2 = RecordingSyncLink()
        val c2 = SyncConsumer(link2, store, RecordingSyncListener())
        assertTrue(c2.resume())
        assertEquals(120L, link2.resumes[0].second)
    }

    @Test
    fun anOutOfOrderFrameIsRefusedAndReRequested() {
        val (c, store, link) = consumer()
        val body = payload(200)
        store.save(session(body.size.toLong(), Op2Sync.crc32(body)))
        c.startSession(sid)
        assertFalse(c.onBulkFrame(frame(50, body.copyOfRange(50, 100))))
        assertEquals(2, link.resumes.size)
        assertEquals(0L, link.resumes[1].second)
    }

    @Test
    fun aFrameForAnotherSessionIsIgnored() {
        val (c, store, _) = consumer()
        val body = payload(100)
        store.save(session(body.size.toLong(), Op2Sync.crc32(body)))
        c.startSession(sid)
        val other = Op2Sync.build(
            Op2Sync.Header(ByteArray(16) { 9 }, 0, body.size, 0), body, 512
        )!!
        assertFalse(c.onBulkFrame(other))
    }

    @Test
    fun aCorruptSessionIsNotStarted() {
        val (c, store, link) = consumer()
        store.save(session(100, 1, 0).copy(corrupt = true))
        assertFalse(c.startSession(sid))
        assertEquals(0, link.resumes.size)
    }

    @Test
    fun anAlreadySyncedSessionIsNotStarted() {
        val (c, store, link) = consumer()
        store.save(session(100, 1, 0).copy(synced = true))
        assertFalse(c.startSession(sid))
        assertEquals(0, link.resumes.size)
    }

    @Test
    fun progressIsReportedPerFrame() {
        val (c, store, _) = consumer()
        val body = payload(200)
        store.save(session(body.size.toLong(), Op2Sync.crc32(body)))
        val listener = RecordingSyncListener()
        val consumer = SyncConsumer(RecordingSyncLink(), store, listener)
        consumer.startSession(sid)
        consumer.onBulkFrame(frame(0, body.copyOfRange(0, 100)))
        assertEquals(1, listener.progress.size)
        assertEquals(100L, listener.progress[0].second)
        assertEquals(200L, listener.progress[0].third)
        assertNotNull(store.load(sid))
    }
}

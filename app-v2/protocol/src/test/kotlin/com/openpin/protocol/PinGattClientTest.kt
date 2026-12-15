package com.openpin.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinGattClientTest {

    private class RecordingListener : PinGattClient.Listener {
        val snapshots = ArrayList<PinGattClient.Snapshot>()
        val statuses = ArrayList<Op2Status.Status>()
        val envelopes = ArrayList<Op2Envelope.Envelope>()
        val errors = ArrayList<Pair<String, String>>()
        val syncFrames = ArrayList<Op2Sync.Parsed>()
        var deviceInfo: Triple<String?, String?, String?>? = null
        var battery: Int = -1

        override fun onSnapshot(snapshot: PinGattClient.Snapshot) {
            snapshots += snapshot
        }

        override fun onStatus(status: Op2Status.Status) {
            statuses += status
        }

        override fun onEnvelope(envelope: Op2Envelope.Envelope) {
            envelopes += envelope
        }

        override fun onSyncFrame(frame: Op2Sync.Parsed) {
            syncFrames += frame
        }

        override fun onDeviceInfo(manufacturer: String?, model: String?, firmware: String?) {
            deviceInfo = Triple(manufacturer, model, firmware)
        }

        override fun onBatteryLevel(percent: Int) {
            battery = percent
        }

        override fun onError(code: String, message: String) {
            errors += code to message
        }
    }

    private class RecordingSink : PcmSink {
        val events = ArrayList<String>()
        val pcm = ArrayList<ByteArray>()
        val gaps = ArrayList<Long>()
        val endings = ArrayList<Triple<String?, String?, Boolean>>()

        override fun onPcm(pcm: ByteArray) {
            this.pcm += pcm
            events += "pcm"
        }

        override fun onGap(lostFrames: Long) {
            gaps += lostFrames
            events += "gap:$lostFrames"
        }

        override fun onSessionStart(sessionId: String?) {
            events += "start:$sessionId"
        }

        override fun onSessionEnd(sessionId: String?, reason: String?, storedOffline: Boolean) {
            endings += Triple(sessionId, reason, storedOffline)
            events += "end:$sessionId"
        }
    }

    private fun FakeGattTransport.deliverAudioStart(sessionId: String) = deliverNotify(
        Op2Uuids.CONTROL,
        """{"v":2,"type":"audio_start","session_id":"$sessionId","mode":"dictation","trigger":"button_short"}"""
            .toByteArray(Charsets.UTF_8),
    )

    private fun FakeGattTransport.deliverAudioEnd(
        sessionId: String,
        reason: String = "button",
        storedOffline: Boolean = false,
    ) = deliverNotify(
        Op2Uuids.CONTROL,
        """{"v":2,"type":"audio_end","session_id":"$sessionId","reason":"$reason","stored_offline":$storedOffline}"""
            .toByteArray(Charsets.UTF_8),
    )

    private fun FakeGattTransport.deliverAudio(seq: Int, flags: Int = 0) = deliverNotify(
        Op2Uuids.AUDIO, Op2Frame.build(seq, flags, ByteArray(Op2Frame.PCM_BYTES) { it.toByte() })
    )

    private fun token() = ByteArray(32) { it.toByte() }

    private fun statusBytes(
        state: Int = Op2Status.State.IDLE.code,
        flags: Int = Op2Status.FLAG_BONDED or Op2Status.FLAG_AUTHED,
    ) = Op2Status.pack(
        Op2Status.Status(
            state = Op2Status.State.fromCode(state),
            batteryMv = 3900, batteryPct = 70, bufferUsedPct = 5, flags = flags,
            fwMajor = 2, fwMinor = 7, uptimeS = 10,
        )
    )

    /** Drive a client from connect to the notification setup. */
    private fun bringUp(
        transport: FakeGattTransport,
        client: PinGattClient,
        mtu: Int = 247,
        phy: Int = GattPhy.LE_2M,
    ) {
        client.connect("AA:BB:CC:DD:EE:FF")
        transport.deliverConnected()
        transport.deliverServices()
        transport.deliverMtu(mtu)
        transport.deliverPhy(phy, phy)
        transport.deliverBond(true)
        for (uuid in Op2Uuids.NOTIFY_CHARACTERISTICS) {
            transport.deliverDescriptor(uuid)
        }
    }

    @Test
    fun gattQueueSerializesReadsAndWritesAndDropsStaleWork() {
        val q = GattQueue()
        val events = mutableListOf<Int>()
        for (i in 1..4) assertTrue(q.submit({ events.add(i); i != 2 }, { events.add(-i) }))
        assertEquals(listOf(1), events)
        q.completed()
        assertEquals(listOf(1, 2, -2, 3), events)
        q.clear()
        q.completed()
        assertEquals(listOf(1, 2, -2, 3), events)
        assertFalse(q.submit({ false }, {}))
    }

    @Test
    fun bondAndStaleStatusDoNotAuthenticate() {
        val t = FakeGattTransport()
        val c = PinGattClient(t, { token() })
        bringUp(t, c)
        t.deliverNotify(Op2Uuids.STATUS, statusBytes(flags = Op2Status.FLAG_BONDED))
        assertFalse(c.snapshot().authed)
        t.deliverNotify(Op2Uuids.CONTROL, """{"v":2,"type":"error","code":"BAD_TOKEN","message":"wrong"}""".toByteArray())
        t.deliverNotify(Op2Uuids.STATUS, statusBytes())
        assertEquals(PinGattClient.Phase.FAILED, c.snapshot().phase)
        assertFalse(c.snapshot().authed)
    }

    @Test
    fun fullBringUpReachesReady() {
        val transport = FakeGattTransport()
        val listener = RecordingListener()
        val client = PinGattClient(transport, { token() })
        client.listener = listener

        bringUp(transport, client)

        assertEquals(PinGattClient.Phase.AUTHENTICATING, client.snapshot().phase)
        // A reconnect must never replace a pin's secret before authentication.
        assertFalse(transport.writes.any { it.first == Op2Uuids.TOKEN })
        val hello = transport.lastControl()
        assertNotNull(hello)
        assertEquals(Op2Envelope.Type.HELLO, hello!!.type)
        assertNotNull(hello.token)

        // the pin answers with a status push
        transport.deliverNotify(Op2Uuids.STATUS, statusBytes())
        assertEquals(PinGattClient.Phase.READY, client.snapshot().phase)
        assertTrue(client.snapshot().authed)
        assertEquals(1, listener.statuses.size)
    }

    @Test
    fun negotiationOrderIsConnectDiscoverMtuPhyBondCccd() {
        val transport = FakeGattTransport()
        val client = PinGattClient(transport, { token() })
        bringUp(transport, client)
        val order = transport.calls.filter {
            it.startsWith("connect") || it.startsWith("discover") ||
                it.startsWith("requestMtu") || it.startsWith("requestPhy") ||
                it.startsWith("createBond") || it.startsWith("writeDescriptor")
        }
        assertEquals("connect(AA:BB:CC:DD:EE:FF, auto=false)", order[0])
        assertEquals("discoverServices", order[1])
        assertEquals("requestMtu(247)", order[2])
        assertEquals("requestPhy(2,2)", order[3])
        assertEquals("createBond(AA:BB:CC:DD:EE:FF)", order[4])
        assertEquals(5, order.count { it.startsWith("writeDescriptor") })
    }

    @Test
    fun duplicateNegotiationCallbacksDoNotRestartTheSetup() {
        val transport = FakeGattTransport(bonded = true)
        val client = PinGattClient(transport, { token() })
        client.connect("AA:BB:CC:DD:EE:FF")
        transport.deliverConnected()
        transport.deliverServices()
        transport.deliverMtu(247)
        transport.deliverPhy(GattPhy.LE_2M, GattPhy.LE_2M)
        val descriptors = transport.descriptors.size
        assertEquals(1, descriptors)
        // a real stack may deliver the same result twice
        transport.deliverMtu(247)
        transport.deliverPhy(GattPhy.LE_2M, GattPhy.LE_2M)
        assertEquals(descriptors, transport.descriptors.size)
    }

    @Test
    fun alreadyBondedSkipsPairing() {
        val transport = FakeGattTransport(bonded = true)
        val client = PinGattClient(transport, { token() })
        bringUp(transport, client)
        assertFalse(transport.calls.any { it.startsWith("createBond") })
        assertEquals(PinGattClient.Phase.AUTHENTICATING, client.snapshot().phase)
    }

    @Test
    fun refusedBondIsReportedWithTheHoldButtonAdvice() {
        val transport = FakeGattTransport(refuseBond = true)
        val listener = RecordingListener()
        val client = PinGattClient(transport, { token() })
        client.listener = listener

        client.connect("AA:BB:CC:DD:EE:FF")
        transport.deliverConnected()
        transport.deliverServices()
        transport.deliverMtu(247)
        transport.deliverPhy(GattPhy.LE_2M, GattPhy.LE_2M)

        assertEquals(PinGattClient.Phase.FAILED, client.snapshot().phase)
        assertTrue(listener.errors.any { it.first == "PAIRING_REFUSED" })
    }

    @Test
    fun linkDroppedWhileBondingTellsTheUserToHoldTheButton() {
        val transport = FakeGattTransport()
        val listener = RecordingListener()
        val client = PinGattClient(transport, { token() })
        client.listener = listener

        client.connect("AA:BB:CC:DD:EE:FF")
        transport.deliverConnected()
        transport.deliverServices()
        transport.deliverMtu(247)
        transport.deliverPhy(GattPhy.LE_2M, GattPhy.LE_2M)
        assertEquals(PinGattClient.Phase.BONDING, client.snapshot().phase)

        transport.deliverDisconnected(8)
        assertEquals(PinGattClient.Phase.DISCONNECTED, client.snapshot().phase)
        assertTrue(listener.errors.any { it.first == "PAIRING_REFUSED" })
        assertTrue(
            listener.errors.first { it.first == "PAIRING_REFUSED" }.second
                .contains("Hold", ignoreCase = true)
        )
    }

    @Test
    fun missingServiceFails() {
        val transport = FakeGattTransport(services = emptyList())
        val listener = RecordingListener()
        val client = PinGattClient(transport, { token() })
        client.listener = listener
        client.connect("AA:BB:CC:DD:EE:FF")
        transport.deliverConnected()
        transport.deliverServices()
        assertEquals(PinGattClient.Phase.FAILED, client.snapshot().phase)
        assertTrue(listener.errors.any { it.first == "SERVICE_MISSING" })
    }

    @Test
    fun missingCharacteristicFails() {
        val partial = listOf(
            GattService(
                Op2Uuids.SERVICE,
                listOf(GattCharacteristic(Op2Uuids.AUDIO, GattProperty.NOTIFY))
            )
        )
        val transport = FakeGattTransport(services = partial)
        val listener = RecordingListener()
        val client = PinGattClient(transport, { token() })
        client.listener = listener
        client.connect("AA:BB:CC:DD:EE:FF")
        transport.deliverConnected()
        transport.deliverServices()
        assertEquals(PinGattClient.Phase.FAILED, client.snapshot().phase)
        assertTrue(listener.errors.any { it.first == "CHARACTERISTIC_MISSING" })
    }

    @Test
    fun smallMtuDegradesInsteadOfGoingReady() {
        val transport = FakeGattTransport()
        val listener = RecordingListener()
        val client = PinGattClient(transport, { token() })
        client.listener = listener
        bringUp(transport, client, mtu = 23, phy = GattPhy.LE_2M)
        transport.deliverNotify(Op2Uuids.STATUS, statusBytes())
        assertEquals(PinGattClient.Phase.DEGRADED, client.snapshot().phase)
        assertTrue(listener.errors.any { it.first == "LINK_DEGRADED" })
    }

    @Test
    fun oneMegabitPhyDegrades() {
        val transport = FakeGattTransport()
        val client = PinGattClient(transport, { token() })
        bringUp(transport, client, mtu = 247, phy = GattPhy.LE_1M)
        transport.deliverNotify(Op2Uuids.STATUS, statusBytes())
        assertEquals(PinGattClient.Phase.DEGRADED, client.snapshot().phase)
    }

    @Test
    fun audioNotificationsReachTheInjectedSink() {
        val transport = FakeGattTransport()
        var pcmBytes = 0
        var sessionStarts = 0
        val sink = object : PcmSink {
            override fun onPcm(pcm: ByteArray) {
                pcmBytes += pcm.size
            }
            override fun onGap(lostFrames: Long) = Unit
            override fun onSessionStart(sessionId: String?) {
                sessionStarts++
            }
            override fun onSessionEnd(sessionId: String?, reason: String?, storedOffline: Boolean) = Unit
        }
        val client = PinGattClient(transport, { token() }, sink = sink)
        bringUp(transport, client)

        val frame = Op2Frame.build(0, Op2Frame.FLAG_FIRST, ByteArray(Op2Frame.PCM_BYTES))
        transport.deliverNotify(Op2Uuids.AUDIO, frame)

        assertEquals(1, client.audio.chunks)
        assertEquals(Op2Frame.PCM_BYTES.toLong(), client.audio.bytes)
        // the sink the caller passed in is the one the uplink feeds
        assertEquals(Op2Frame.PCM_BYTES, pcmBytes)
        assertEquals(1, sessionStarts)
        // and the snapshot carries the counters the capture panel renders
        assertEquals(1L, client.snapshot().chunks)
        assertEquals(Op2Frame.PCM_BYTES.toLong(), client.snapshot().pcmBytes)
    }

    @Test
    fun withoutASinkTheUplinkStillCountsButDropsThePcm() {
        val transport = FakeGattTransport()
        val client = PinGattClient(transport, { token() })
        bringUp(transport, client)
        val frame = Op2Frame.build(0, Op2Frame.FLAG_FIRST, ByteArray(Op2Frame.PCM_BYTES))
        transport.deliverNotify(Op2Uuids.AUDIO, frame)
        assertEquals(1, client.audio.chunks)
        assertEquals(Op2Frame.PCM_BYTES.toLong(), client.audio.bytes)
    }

    @Test
    fun controlsAndPcmReachTheInjectedSinkInOrderWithoutLast() {
        val transport = FakeGattTransport()
        val sink = RecordingSink()
        val listener = RecordingListener()
        val client = PinGattClient(transport, { token() }, sink = sink)
        client.listener = listener
        bringUp(transport, client)
        transport.deliverAudioStart("s1")
        assertTrue(listener.snapshots.last().recording)
        assertEquals("s1", listener.snapshots.last().captureSessionId)
        assertEquals(0L, client.snapshot().chunks)
        transport.deliverAudio(0, Op2Frame.FLAG_FIRST)
        transport.deliverAudio(1)
        transport.deliverAudioEnd("s1", "timeout", true)

        assertEquals(listOf("start:s1", "pcm", "pcm", "end:s1"), sink.events)
        assertEquals(listOf(Triple("s1", "timeout", true)), sink.endings)
        assertEquals(2, sink.pcm.size)
        assertTrue(ByteArray(Op2Frame.PCM_BYTES) { it.toByte() }.contentEquals(sink.pcm[0]))
        val ended = client.snapshot()
        assertFalse(ended.recording)
        assertEquals("s1", ended.captureSessionId)
        assertEquals(2L, ended.chunks)
        assertEquals(2L * Op2Frame.PCM_BYTES, ended.pcmBytes)
        assertEquals(client.audio.recording, ended.recording)
        assertEquals(client.audio.sessionId, ended.captureSessionId)
        assertEquals(ended, listener.snapshots.last())
        assertEquals(listOf(Op2Envelope.Type.AUDIO_START, Op2Envelope.Type.AUDIO_END),
            listener.envelopes.map { it.type })
    }

    @Test
    fun sequentialControlCapturesRestartSequenceAndResetOnlyAtStart() {
        val transport = FakeGattTransport()
        val sink = RecordingSink()
        var now = 0L
        val client = PinGattClient(transport, { token() }, sink = sink, clock = { now })
        bringUp(transport, client)
        transport.deliverAudioStart("s1")
        transport.deliverAudio(0, Op2Frame.FLAG_FIRST)
        now = 1000
        transport.deliverAudio(3, Op2Frame.FLAG_GAP or Op2Frame.FLAG_OVERRUN)
        transport.deliverAudio(3)
        transport.deliverAudioEnd("s1")
        val ended = client.snapshot()
        assertEquals(2L, ended.chunks)
        assertEquals(2L * Op2Frame.PCM_BYTES, ended.pcmBytes)
        assertEquals(3L, ended.droppedFrames)
        assertEquals(1L, ended.gapEvents)
        assertEquals(2.0, ended.notifyRateHz, 0.0)
        transport.deliverAudioEnd("s1")
        assertEquals(ended, client.snapshot())

        transport.deliverAudioStart("s2")
        val started = client.snapshot()
        assertTrue(started.recording)
        assertEquals("s2", started.captureSessionId)
        assertEquals(0L, started.chunks)
        assertEquals(0L, started.pcmBytes)
        assertEquals(0L, started.droppedFrames)
        assertEquals(0L, started.gapEvents)
        assertEquals(0.0, started.notifyRateHz, 0.0)
        now = 5000
        transport.deliverAudio(0, Op2Frame.FLAG_FIRST)
        transport.deliverAudioStart("s2")
        transport.deliverAudio(0, Op2Frame.FLAG_FIRST)
        transport.deliverAudioEnd("s1", "error", true)
        assertTrue(client.snapshot().recording)
        assertEquals(1L, client.snapshot().chunks)
        now = 5010
        transport.deliverAudio(1)
        transport.deliverAudioEnd("s2")
        assertEquals(2L, client.snapshot().chunks)
        assertEquals(1L, client.snapshot().droppedFrames)
        assertEquals(0L, client.snapshot().gapEvents)
        assertEquals(0.0, client.snapshot().notifyRateHz, 0.0)
        assertEquals(listOf(2L), sink.gaps)
        assertEquals(listOf(Triple("s1", "button", false), Triple("s2", "button", false)),
            sink.endings)
        assertEquals(4, sink.pcm.size)
    }

    @Test
    fun lastAndDuplicateControlsEndTheSinkExactlyOnceWithControlMetadata() {
        val transport = FakeGattTransport()
        val sink = RecordingSink()
        val client = PinGattClient(transport, { token() }, sink = sink)
        bringUp(transport, client)
        transport.deliverAudioStart("s1")
        transport.deliverAudioStart("s1")
        transport.deliverAudio(0, Op2Frame.FLAG_FIRST or Op2Frame.FLAG_LAST)
        assertTrue(client.snapshot().recording)
        assertTrue(sink.endings.isEmpty())
        transport.deliverAudioEnd("other", "error", true)
        assertTrue(client.snapshot().recording)
        transport.deliverAudioEnd("s1", "button", true)
        val ended = client.snapshot()
        transport.deliverAudioEnd("s1", "timeout")
        transport.deliverAudioStart("s1")
        transport.deliverAudio(0, Op2Frame.FLAG_FIRST or Op2Frame.FLAG_LAST)
        assertEquals(ended, client.snapshot())
        assertEquals(listOf("start:s1", "pcm", "end:s1"), sink.events)
        assertEquals(listOf(Triple("s1", "button", true)), sink.endings)
    }

    @Test
    fun emptyOfflineCaptureStillOpensAndClosesTheSink() {
        val transport = FakeGattTransport()
        val sink = RecordingSink()
        val client = PinGattClient(transport, { token() }, sink = sink)
        bringUp(transport, client)
        transport.deliverAudioStart("offline")
        transport.deliverAudioEnd("offline", "button", true)
        transport.deliverAudioEnd("offline", "button", true)
        assertEquals(listOf("start:offline", "end:offline"), sink.events)
        assertEquals(listOf(Triple("offline", "button", true)), sink.endings)
        assertFalse(client.snapshot().recording)
        assertEquals(0L, client.snapshot().chunks)
        assertEquals(0L, client.snapshot().pcmBytes)
    }

    @Test
    fun envelopeListenersSeeTheUpdatedCaptureState() {
        val transport = FakeGattTransport()
        val sink = RecordingSink()
        val client = PinGattClient(transport, { token() }, sink = sink)
        val states = ArrayList<PinGattClient.Snapshot>()
        client.listener = object : PinGattClient.Listener {
            override fun onEnvelope(envelope: Op2Envelope.Envelope) {
                states += client.snapshot()
            }
        }
        bringUp(transport, client)
        transport.deliverAudioStart("s1")
        transport.deliverAudio(0, Op2Frame.FLAG_FIRST)
        transport.deliverAudioEnd("s1")
        assertTrue(states[0].recording)
        assertEquals("s1", states[0].captureSessionId)
        assertFalse(states[1].recording)
        assertEquals(1L, states[1].chunks)
    }

    @Test
    fun disconnectEndsCaptureOnceAndRetainsCountersUntilTheNextCapture() {
        for (userInitiated in listOf(false, true)) {
            val transport = FakeGattTransport()
            val sink = RecordingSink()
            val listener = RecordingListener()
            val client = PinGattClient(transport, { token() }, sink = sink)
            client.listener = listener
            bringUp(transport, client)
            transport.deliverAudioStart("s1")
            transport.deliverAudio(0, Op2Frame.FLAG_FIRST)
            if (userInitiated) {
                client.disconnect()
                assertFalse(client.snapshot().recording)
                assertEquals(1, sink.endings.size)
            }
            transport.deliverDisconnected()
            transport.deliverDisconnected()
            val disconnected = client.snapshot()
            assertEquals(PinGattClient.Phase.DISCONNECTED, disconnected.phase)
            assertFalse(disconnected.recording)
            assertEquals(null, disconnected.captureSessionId)
            assertEquals(1L, disconnected.chunks)
            assertEquals(Op2Frame.PCM_BYTES.toLong(), disconnected.pcmBytes)
            assertEquals(disconnected, listener.snapshots.last())
            assertEquals(listOf(Triple("s1", "disconnected", false)), sink.endings)
            transport.deliverAudioStart("late")
            transport.deliverAudio(0, Op2Frame.FLAG_FIRST)
            transport.deliverAudioEnd("s1")
            assertEquals(disconnected, client.snapshot())
            assertEquals(1, sink.pcm.size)

            bringUp(transport, client)
            assertFalse(client.snapshot().recording)
            assertEquals(null, client.snapshot().captureSessionId)
            assertEquals(1L, client.snapshot().chunks)
            transport.deliverAudioStart("s2")
            assertEquals(0L, client.snapshot().chunks)
            transport.deliverAudio(0, Op2Frame.FLAG_FIRST)
            transport.deliverAudioEnd("s2")
            assertEquals(0L, client.snapshot().droppedFrames)
            assertEquals(listOf("start:s1", "pcm", "end:s1", "start:s2", "pcm", "end:s2"),
                sink.events)
        }
    }

    @Test
    fun reconnectWithoutDisconnectCallbackTerminatesTheOldSink() {
        val transport = FakeGattTransport()
        val sink = RecordingSink()
        val client = PinGattClient(transport, { token() }, sink = sink)
        bringUp(transport, client)
        transport.deliverAudioStart("s1")
        transport.deliverAudio(0, Op2Frame.FLAG_FIRST)
        bringUp(transport, client)
        assertFalse(client.snapshot().recording)
        assertEquals(null, client.snapshot().captureSessionId)
        assertEquals(1L, client.snapshot().chunks)
        assertEquals(listOf(Triple("s1", "disconnected", false)), sink.endings)
        transport.deliverAudioStart("s2")
        transport.deliverAudio(0, Op2Frame.FLAG_FIRST)
        transport.deliverAudioEnd("s2")
        assertEquals(1L, client.snapshot().chunks)
        assertEquals(0L, client.snapshot().droppedFrames)
        assertEquals(2, sink.endings.size)
    }

    @Test
    fun controlNotificationsAreDecoded() {
        val transport = FakeGattTransport()
        val listener = RecordingListener()
        val client = PinGattClient(transport, { token() })
        client.listener = listener
        bringUp(transport, client)

        val json = """{"v":2,"type":"audio_start","session_id":"s1","mode":"dictation",
            "trigger":"button_short"}"""
        transport.deliverNotify(Op2Uuids.CONTROL, json.toByteArray(Charsets.UTF_8))
        assertEquals(1, listener.envelopes.size)
        assertEquals(Op2Envelope.Type.AUDIO_START, listener.envelopes[0].type)
    }

    @Test
    fun malformedControlNotificationIsReported() {
        val transport = FakeGattTransport()
        val listener = RecordingListener()
        val client = PinGattClient(transport, { token() })
        client.listener = listener
        bringUp(transport, client)
        transport.deliverNotify(Op2Uuids.CONTROL, "not json".toByteArray(Charsets.UTF_8))
        assertTrue(listener.errors.any { it.first == "BAD_JSON" })
    }

    @Test
    fun thePinHelloIsAnsweredWithHelloAck() {
        val transport = FakeGattTransport()
        val client = PinGattClient(transport, { token() })
        bringUp(transport, client)
        val before = transport.controlWrites().size
        val json = """{"v":2,"type":"hello","device_id":"pin","fw":"2.7"}"""
        transport.deliverNotify(Op2Uuids.CONTROL, json.toByteArray(Charsets.UTF_8))
        val writes = transport.controlWrites()
        assertEquals(before + 1, writes.size)
        val ack = Op2Envelope.parse(writes.last()).envelope
        assertEquals(Op2Envelope.Type.HELLO_ACK, ack!!.type)
        assertEquals(true, ack.ok)
    }

    @Test
    fun tokenMismatchIsReportedAndNotAuthed() {
        val transport = FakeGattTransport()
        val listener = RecordingListener()
        val client = PinGattClient(transport, { token() })
        client.listener = listener
        bringUp(transport, client)
        val json = """{"v":2,"type":"error","code":"BAD_TOKEN","message":"mismatch"}"""
        transport.deliverNotify(Op2Uuids.CONTROL, json.toByteArray(Charsets.UTF_8))
        assertTrue(listener.errors.any { it.first == "BAD_TOKEN" })
        assertFalse(client.snapshot().authed)
    }

    @Test
    fun syncFramesAreParsed() {
        val transport = FakeGattTransport()
        val listener = RecordingListener()
        val client = PinGattClient(transport, { token() })
        client.listener = listener
        bringUp(transport, client)
        val payload = ByteArray(32) { it.toByte() }
        val frame = Op2Sync.build(
            Op2Sync.Header(ByteArray(16), 0, payload.size, 0), payload, 244
        )!!
        transport.deliverNotify(Op2Uuids.SYNC, frame)
        assertEquals(1, listener.syncFrames.size)
        assertEquals(32, listener.syncFrames[0].payload.size)
    }

    @Test
    fun deviceInformationAndBatteryAreRead() {
        val transport = FakeGattTransport()
        val listener = RecordingListener()
        val client = PinGattClient(transport, { token() })
        client.listener = listener
        bringUp(transport, client)
        assertTrue(transport.reads.contains(Op2Uuids.DIS_MANUFACTURER))
        transport.deliverRead(Op2Uuids.DIS_MANUFACTURER, "open-pin".toByteArray())
        transport.deliverRead(Op2Uuids.DIS_MODEL, "xiao".toByteArray())
        transport.deliverRead(Op2Uuids.DIS_FIRMWARE, "2.7".toByteArray())
        transport.deliverRead(Op2Uuids.BATTERY_LEVEL, byteArrayOf(70))
        assertEquals(Triple("open-pin", "xiao", "2.7"), listener.deviceInfo)
        assertEquals(70, listener.battery)
    }

    @Test
    fun ttsChunkUsesWriteWithoutResponse() {
        val transport = FakeGattTransport()
        val client = PinGattClient(transport, { token() })
        bringUp(transport, client)
        assertTrue(
            client.sendTtsChunk(0, Op2Frame.FLAG_FIRST, ByteArray(Op2Frame.PCM_BYTES))
        )
        assertTrue(
            transport.calls.any {
                it == "write(${Op2Uuids.TTS},type=${GattWriteType.NO_RESPONSE})"
            }
        )
    }

    @Test
    fun reconnectResetsTheSession() {
        val transport = FakeGattTransport()
        val client = PinGattClient(transport, { token() })
        bringUp(transport, client)
        transport.deliverNotify(Op2Uuids.STATUS, statusBytes())
        assertTrue(client.snapshot().authed)

        client.disconnect()
        assertEquals(PinGattClient.Phase.DISCONNECTED, client.snapshot().phase)
        assertFalse(client.snapshot().authed)

        bringUp(transport, client)
        assertEquals(PinGattClient.Phase.AUTHENTICATING, client.snapshot().phase)
        assertFalse(client.snapshot().authed)
    }

    @Test
    fun sendingBeforeConnectIsRefused() {
        val transport = FakeGattTransport()
        val client = PinGattClient(transport, { token() })
        assertFalse(client.sendControl(Op2Envelope.hello(token())))
    }
}

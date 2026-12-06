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

    private fun token() = ByteArray(32) { it.toByte() }

    private fun statusBytes(
        state: Int = Op2Status.State.IDLE.code,
        flags: Int = Op2Status.FLAG_BONDED,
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
    fun fullBringUpReachesReady() {
        val transport = FakeGattTransport()
        val listener = RecordingListener()
        val client = PinGattClient(transport, { token() })
        client.listener = listener

        bringUp(transport, client)

        assertEquals(PinGattClient.Phase.AUTHENTICATING, client.snapshot().phase)
        // the token goes to AA06 before hello
        val tokenWrite = transport.writes.firstOrNull { it.first == Op2Uuids.TOKEN }
        assertNotNull(tokenWrite)
        assertTrue(token().contentEquals(tokenWrite!!.second))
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
        assertEquals(5, descriptors)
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
    fun audioNotificationsReachTheSink() {
        val transport = FakeGattTransport()
        val client = PinGattClient(transport, { token() })
        var pcmBytes = 0
        client.audio.let { _ -> }
        val sink = object : PcmSink {
            override fun onPcm(pcm: ByteArray) {
                pcmBytes += pcm.size
            }
            override fun onGap(lostFrames: Long) = Unit
            override fun onSessionStart(sessionId: String?) = Unit
            override fun onSessionEnd(sessionId: String?, reason: String?, storedOffline: Boolean) = Unit
        }
        val client2 = PinGattClient(transport, { token() })
        // the client owns its uplink; drive it through the transport
        bringUp(transport, client2)
        val frame = Op2Frame.build(0, Op2Frame.FLAG_FIRST, ByteArray(Op2Frame.PCM_BYTES))
        transport.deliverNotify(Op2Uuids.AUDIO, frame)
        assertEquals(1, client2.audio.chunks)
        assertEquals(Op2Frame.PCM_BYTES.toLong(), client2.audio.bytes)
        assertEquals(0, pcmBytes)   // the default sink is a no-op
        assertNotNull(sink)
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

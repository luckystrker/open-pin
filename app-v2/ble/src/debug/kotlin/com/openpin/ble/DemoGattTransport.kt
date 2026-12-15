package com.openpin.ble

import com.openpin.protocol.GattCharacteristic
import com.openpin.protocol.GattListener
import com.openpin.protocol.GattProperty
import com.openpin.protocol.GattService
import com.openpin.protocol.GattTransport
import com.openpin.protocol.GattWriteType
import com.openpin.protocol.Op2Envelope
import com.openpin.protocol.Op2Frame
import com.openpin.protocol.Op2Status
import com.openpin.protocol.Op2Sync
import com.openpin.protocol.Op2Token
import com.openpin.protocol.Op2Uuids
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A scripted pin for screenshots and demos.
 *
 * It speaks the real wire format and drives the app's own link state machine,
 * so everything the UI shows is produced by the app's normal code path. It is
 * inert unless the activity is started with the `demo` extra.
 */
class DemoGattTransport(private val scenario: String) : GattTransport {

    override var listener: GattListener? = null
    override val connected: Boolean get() = live

    private var live = false
    private var address = "DE:AD:BE:EF:00:01"
    private var timer = Executors.newSingleThreadScheduledExecutor()
    private var audioSeq = 0
    private var frames = 0
    private var captureId = ""
    private var capturing = false
    private var sessionScheduled = false
    private var deleted = false
    private var audioTask: java.util.concurrent.ScheduledFuture<*>? = null

    private val services = listOf(
        GattService(
            Op2Uuids.SERVICE,
            listOf(
                GattCharacteristic(Op2Uuids.AUDIO, GattProperty.NOTIFY),
                GattCharacteristic(
                    Op2Uuids.CONTROL, GattProperty.WRITE or GattProperty.NOTIFY
                ),
                GattCharacteristic(
                    Op2Uuids.TTS,
                    GattProperty.WRITE_NO_RESPONSE or GattProperty.NOTIFY
                ),
                GattCharacteristic(
                    Op2Uuids.STATUS, GattProperty.READ or GattProperty.NOTIFY
                ),
                GattCharacteristic(
                    Op2Uuids.SYNC, GattProperty.WRITE or GattProperty.NOTIFY
                ),
                GattCharacteristic(Op2Uuids.TOKEN, GattProperty.WRITE),
                GattCharacteristic(Op2Uuids.PROVISION, GattProperty.WRITE),
            )
        ),
        GattService(
            Op2Uuids.DEVICE_INFORMATION,
            listOf(
                GattCharacteristic(Op2Uuids.DIS_MANUFACTURER, GattProperty.READ),
                GattCharacteristic(Op2Uuids.DIS_MODEL, GattProperty.READ),
                GattCharacteristic(Op2Uuids.DIS_FIRMWARE, GattProperty.READ),
            )
        ),
        GattService(
            Op2Uuids.BATTERY,
            listOf(GattCharacteristic(Op2Uuids.BATTERY_LEVEL, GattProperty.READ))
        ),
    )

    override fun connect(address: String, autoConnect: Boolean): Boolean {
        this.address = address
        if (timer.isShutdown) timer = Executors.newSingleThreadScheduledExecutor()
        sessionScheduled = false
        live = true
        timer.schedule({ listener?.onConnected() }, 150, TimeUnit.MILLISECONDS)
        return true
    }

    override fun disconnect() {
        live = false
        timer.shutdownNow()
        listener?.onDisconnected(0)
    }

    override fun discoverServices(): Boolean {
        timer.schedule({ listener?.onServicesDiscovered(services) }, 150,
            TimeUnit.MILLISECONDS)
        return true
    }

    override fun requestMtu(mtu: Int): Boolean {
        timer.schedule({ listener?.onMtuChanged(if (scenario == "degraded") 185 else 247, 0) }, 120,
            TimeUnit.MILLISECONDS)
        return true
    }

    override fun requestPhy(txPhy: Int, rxPhy: Int): Boolean {
        timer.schedule({ listener?.onPhyChanged(2, 2, 0) }, 120,
            TimeUnit.MILLISECONDS)
        return true
    }

    override fun setNotification(characteristic: UUID, enable: Boolean): Boolean = true

    override fun writeDescriptor(
        characteristic: UUID,
        descriptor: UUID,
        value: ByteArray,
    ): Boolean {
        timer.schedule({ listener?.onDescriptorWritten(characteristic, 0) }, 60,
            TimeUnit.MILLISECONDS)
        return true
    }

    override fun writeCharacteristic(
        characteristic: UUID,
        value: ByteArray,
        writeType: Int,
    ): Boolean {
        timer.schedule({
            listener?.onCharacteristicWritten(characteristic, 0)
            if (characteristic == Op2Uuids.CONTROL) onControl(value)
            if (characteristic == Op2Uuids.SYNC) onSyncWrite(value)
        }, 40, TimeUnit.MILLISECONDS)
        return true
    }

    override fun readCharacteristic(characteristic: UUID): Boolean {
        val value = when (characteristic) {
            Op2Uuids.DIS_MANUFACTURER -> "open-pin".toByteArray()
            Op2Uuids.DIS_MODEL -> "xiao".toByteArray()
            Op2Uuids.DIS_FIRMWARE -> "2.7".toByteArray()
            Op2Uuids.BATTERY_LEVEL -> byteArrayOf(72)
            else -> ByteArray(0)
        }
        timer.schedule({ listener?.onCharacteristicRead(characteristic, value, 0) },
            40, TimeUnit.MILLISECONDS)
        return true
    }

    override fun isBonded(address: String): Boolean = true

    override fun createBond(address: String): Boolean {
        timer.schedule({ listener?.onBondStateChanged(true) }, 120,
            TimeUnit.MILLISECONDS)
        return true
    }

    // ------------------------------------------------------------- scripted
    private fun notify(uuid: UUID, payload: ByteArray) {
        listener?.onCharacteristicChanged(uuid, payload)
    }

    private fun onControl(value: ByteArray) {
        val env = Op2Envelope.parse(value).envelope ?: return
        when (env.type) {
            Op2Envelope.Type.HELLO -> startSession()
            Op2Envelope.Type.OFFLINE_LIST -> answerOfflineList()
            Op2Envelope.Type.DELETE_SESSION -> deleted = true
            else -> Unit
        }
    }

    private fun onSyncWrite(value: ByteArray) {
        val req = Op2Sync.parseResumeRequest(value) ?: return
        streamSession(req.sessionId, req.offset)
    }

    /** The pin's own hello, then a capture, then status pushes. */
    private fun startSession() {
        if (sessionScheduled) return
        sessionScheduled = true
        timer.schedule({
            notify(
                Op2Uuids.CONTROL,
                """{"v":2,"type":"hello","device_id":"open-pin-demo","fw":"2.7",
                   "board":"xiao","battery_mv":3900,"buffer_used_pct":12,
                   "transport":"ble","low_battery_mv":3500,"refuse_mv":3300}"""
                    .trimIndent().toByteArray()
            )
            pushStatus(0)
        }, 200, TimeUnit.MILLISECONDS)

        if (scenario == "capture" || scenario == "all") {
            timer.schedule({ startCapture() }, 900, TimeUnit.MILLISECONDS)
        }
        if (scenario == "sync" || scenario == "all") {
            timer.schedule({ answerOfflineList() }, 900, TimeUnit.MILLISECONDS)
        }
        timer.scheduleAtFixedRate({ pushStatus(if (capturing) 1 else 0) }, 1500, 1500,
            TimeUnit.MILLISECONDS)
    }

    private fun pushStatus(state: Int) {
        val status = Op2Status.pack(
            Op2Status.Status(
                state = Op2Status.State.fromCode(state),
                batteryMv = 3900, batteryPct = 72, bufferUsedPct = 12,
                flags = Op2Status.FLAG_BONDED or Op2Status.FLAG_AUTHED or Op2Status.FLAG_LED_OK or
                    Op2Status.FLAG_LINK_2M,
                fwMajor = 2, fwMinor = 7, uptimeS = 4200,
            )
        )
        notify(Op2Uuids.STATUS, status)
    }

    private fun startCapture() {
        capturing = true
        frames = 0
        audioSeq = 0
        captureId = UUID.randomUUID().toString()
        notify(
            Op2Uuids.CONTROL,
            """{"v":2,"type":"audio_start","session_id":"$captureId",
               "mode":"dictation","trigger":"button_short"}"""
                .trimIndent().toByteArray()
        )
        pushStatus(1)
        audioTask = timer.scheduleAtFixedRate({ pushAudio() }, 20000, 7500, TimeUnit.MICROSECONDS)
        timer.schedule({
            audioTask?.cancel(false)
            capturing = false
            notify(
                Op2Uuids.CONTROL,
                """{"v":2,"type":"audio_end","session_id":"$captureId",
                   "chunks":$frames,"duration_ms":60000,"reason":"button",
                   "stored_offline":false}"""
                    .trimIndent().toByteArray()
            )
            pushStatus(0)
        }, 60000, TimeUnit.MILLISECONDS)
    }

    private fun pushAudio() {
        val pcm = ByteArray(Op2Frame.PCM_BYTES) { ((it * 7) and 0xFF).toByte() }
        val flags = if (frames == 0) Op2Frame.FLAG_FIRST else 0
        notify(Op2Uuids.AUDIO, Op2Frame.build(audioSeq and 0xFFFF, flags, pcm))
        audioSeq++
        frames++
    }

    private val sessionId = ByteArray(16) { (it * 11 + 3).toByte() }
    private val sessionPayload = ByteArray(480) { (it % 251).toByte() }

    private fun answerOfflineList() {
        if (deleted) {
            notify(Op2Uuids.CONTROL, """{"v":2,"type":"offline_list","sessions":[]}""".toByteArray())
            return
        }
        val sid = Op2Token.uuidToString(sessionId)
        val crc = Op2Sync.crc32(sessionPayload)
        notify(
            Op2Uuids.CONTROL,
            """{"v":2,"type":"offline_list","sessions":[
               {"session_id":"$sid","codec":"ima-adpcm","bytes":480,
                "duration_ms":1000,"crc32":$crc,"synced":false}]}"""
                .trimIndent().toByteArray()
        )
    }

    private fun streamSession(sid: ByteArray, offset: Long) {
        var off = offset
        var delayMs = 500L
        var remaining = com.openpin.protocol.sync.SyncConsumer.WINDOW_FRAMES
        while (off < sessionPayload.size && remaining-- > 0) {
            val end = minOf(off + 218, sessionPayload.size.toLong()).toInt()
            val chunk = sessionPayload.copyOfRange(off.toInt(), end)
            val frame = Op2Sync.build(
                Op2Sync.Header(sid, off, chunk.size, 0), chunk, 244
            ) ?: break
            timer.schedule({ notify(Op2Uuids.SYNC, frame) }, delayMs, TimeUnit.MILLISECONDS)
            delayMs += 3000
            off = end.toLong()
        }
    }
}

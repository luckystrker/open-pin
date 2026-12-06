package com.openpin.protocol

import java.util.UUID

/**
 * A scripted GATT transport for the link-logic tests.
 *
 * It records every call, answers the ones a real stack answers immediately and
 * leaves the asynchronous results to the test, so the ordering the client is
 * supposed to produce can be asserted step by step.
 */
class FakeGattTransport(
    private val services: List<GattService> = defaultServices(),
    var bonded: Boolean = false,
    var refuseBond: Boolean = false,
) : GattTransport {

    override var listener: GattListener? = null
    override var connected: Boolean = false
        private set

    val calls = ArrayList<String>()
    val writes = ArrayList<Pair<UUID, ByteArray>>()
    val descriptors = ArrayList<Pair<UUID, ByteArray>>()
    val reads = ArrayList<UUID>()
    var requestedMtu = 0
        private set
    var requestedPhy = 0
        private set
    var disconnectCount = 0
        private set

    override fun connect(address: String, autoConnect: Boolean): Boolean {
        calls += "connect($address, auto=$autoConnect)"
        connected = true
        return true
    }

    override fun disconnect() {
        calls += "disconnect"
        disconnectCount++
        connected = false
    }

    override fun discoverServices(): Boolean {
        calls += "discoverServices"
        return true
    }

    override fun requestMtu(mtu: Int): Boolean {
        calls += "requestMtu($mtu)"
        requestedMtu = mtu
        return true
    }

    override fun requestPhy(txPhy: Int, rxPhy: Int): Boolean {
        calls += "requestPhy($txPhy,$rxPhy)"
        requestedPhy = txPhy
        return true
    }

    override fun setNotification(characteristic: UUID, enable: Boolean): Boolean {
        calls += "setNotification($characteristic,$enable)"
        return true
    }

    override fun writeDescriptor(
        characteristic: UUID,
        descriptor: UUID,
        value: ByteArray,
    ): Boolean {
        calls += "writeDescriptor($characteristic)"
        descriptors += characteristic to value
        return true
    }

    override fun writeCharacteristic(
        characteristic: UUID,
        value: ByteArray,
        writeType: Int,
    ): Boolean {
        calls += "write($characteristic,type=$writeType)"
        writes += characteristic to value
        return true
    }

    override fun readCharacteristic(characteristic: UUID): Boolean {
        calls += "read($characteristic)"
        reads += characteristic
        return true
    }

    override fun isBonded(address: String): Boolean = bonded

    override fun createBond(address: String): Boolean {
        calls += "createBond($address)"
        if (refuseBond) return false
        bonded = true
        return true
    }

    // ------------------------------------------------------------- drivers
    fun deliverConnected() = listener?.onConnected()

    fun deliverDisconnected(status: Int = 8) = listener?.onDisconnected(status)

    fun deliverServices() = listener?.onServicesDiscovered(services)

    fun deliverMtu(mtu: Int, status: Int = 0) = listener?.onMtuChanged(mtu, status)

    fun deliverPhy(tx: Int, rx: Int, status: Int = 0) =
        listener?.onPhyChanged(tx, rx, status)

    fun deliverBond(bonded: Boolean) {
        this.bonded = bonded
        listener?.onBondStateChanged(bonded)
    }

    fun deliverDescriptor(characteristic: UUID, status: Int = 0) =
        listener?.onDescriptorWritten(characteristic, status)

    fun deliverNotify(characteristic: UUID, value: ByteArray) =
        listener?.onCharacteristicChanged(characteristic, value)

    fun deliverRead(characteristic: UUID, value: ByteArray, status: Int = 0) =
        listener?.onCharacteristicRead(characteristic, value, status)

    fun deliverWrite(characteristic: UUID, status: Int = 0) =
        listener?.onCharacteristicWritten(characteristic, status)

    /** The last control envelope written to AA02, decoded. */
    fun lastControl(): Op2Envelope.Envelope? {
        val raw = writes.lastOrNull { it.first == Op2Uuids.CONTROL }?.second ?: return null
        return Op2Envelope.parse(raw).envelope
    }

    fun controlWrites(): List<String> =
        writes.filter { it.first == Op2Uuids.CONTROL }
            .map { String(it.second, Charsets.UTF_8) }

    companion object {
        fun defaultServices(): List<GattService> = listOf(
            GattService(
                Op2Uuids.SERVICE,
                listOf(
                    GattCharacteristic(Op2Uuids.AUDIO, GattProperty.NOTIFY),
                    GattCharacteristic(
                        Op2Uuids.CONTROL,
                        GattProperty.WRITE or GattProperty.NOTIFY
                    ),
                    GattCharacteristic(
                        Op2Uuids.TTS,
                        GattProperty.WRITE_NO_RESPONSE or GattProperty.NOTIFY
                    ),
                    GattCharacteristic(
                        Op2Uuids.STATUS,
                        GattProperty.READ or GattProperty.NOTIFY
                    ),
                    GattCharacteristic(
                        Op2Uuids.SYNC,
                        GattProperty.WRITE or GattProperty.NOTIFY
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
    }
}

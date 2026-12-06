package com.openpin.protocol

import java.util.UUID

/** GATT characteristic properties, as reported by a service discovery. */
object GattProperty {
    const val READ = 0x02
    const val WRITE_NO_RESPONSE = 0x04
    const val WRITE = 0x08
    const val NOTIFY = 0x10
    const val INDICATE = 0x20
}

data class GattCharacteristic(val uuid: UUID, val properties: Int) {
    fun has(mask: Int): Boolean = properties and mask != 0
}

data class GattService(val uuid: UUID, val characteristics: List<GattCharacteristic>)

/** ATT write types, matching the platform constants. */
object GattWriteType {
    const val DEFAULT = 2
    const val NO_RESPONSE = 1
}

/** LE PHY identifiers, matching the platform constants. */
object GattPhy {
    const val LE_1M = 1
    const val LE_2M = 2
}

/**
 * Everything the link logic needs from a GATT stack.
 *
 * The Android implementation lives in `:ble`; the unit tests drive a fake, so
 * the whole connection sequence - MTU and PHY negotiation, CCCD setup, notify
 * dispatch, the bonding gate and reconnect - is exercised on the JVM without a
 * radio.
 */
interface GattTransport {

    /** Set by the client before [connect]; every callback goes through it. */
    var listener: GattListener?

    val connected: Boolean

    fun connect(address: String, autoConnect: Boolean): Boolean

    fun disconnect()

    fun discoverServices(): Boolean

    fun requestMtu(mtu: Int): Boolean

    fun requestPhy(txPhy: Int, rxPhy: Int): Boolean

    fun setNotification(characteristic: UUID, enable: Boolean): Boolean

    fun writeDescriptor(characteristic: UUID, descriptor: UUID, value: ByteArray): Boolean

    fun writeCharacteristic(characteristic: UUID, value: ByteArray, writeType: Int): Boolean

    fun readCharacteristic(characteristic: UUID): Boolean

    fun isBonded(address: String): Boolean

    /** Ask the platform to bond; the result arrives on [GattListener.onBondStateChanged]. */
    fun createBond(address: String): Boolean
}

/** Callbacks from a [GattTransport] into the link logic. */
interface GattListener {

    fun onConnected()

    fun onDisconnected(status: Int)

    fun onServicesDiscovered(services: List<GattService>)

    fun onMtuChanged(mtu: Int, status: Int)

    fun onPhyChanged(txPhy: Int, rxPhy: Int, status: Int)

    fun onDescriptorWritten(characteristic: UUID, status: Int)

    fun onCharacteristicWritten(characteristic: UUID, status: Int)

    fun onCharacteristicRead(characteristic: UUID, value: ByteArray, status: Int)

    fun onCharacteristicChanged(characteristic: UUID, value: ByteArray)

    fun onBondStateChanged(bonded: Boolean)
}

package com.openpin.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.openpin.protocol.GattCharacteristic
import com.openpin.protocol.GattListener
import com.openpin.protocol.GattPhy
import com.openpin.protocol.GattService
import com.openpin.protocol.GattTransport
import com.openpin.protocol.GattWriteType
import java.util.UUID

/**
 * The Android binding of [GattTransport].
 *
 * Everything here is a thin forward: the ordering, the negotiation and the
 * gating live in [com.openpin.protocol.PinGattClient], which the unit tests
 * drive through a fake. This class only translates platform callbacks.
 */
@SuppressLint("MissingPermission")
class AndroidGattTransport(private val context: Context) : GattTransport {

    override var listener: GattListener? = null

    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    // Android permits one outstanding ATT operation. In particular, DIS
    // reads, hello and consecutive sync ACK/delete writes must not overlap.
    private val operations = com.openpin.protocol.GattQueue()
    @Volatile private var gatt: BluetoothGatt? = null
    private var device: BluetoothDevice? = null

    override val connected: Boolean
        get() = gatt != null

    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
            @Suppress("DEPRECATION")
            val peer = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
            if (peer == null || peer != device || gatt == null) return
            val state = intent.getIntExtra(
                BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR
            )
            if (state == BluetoothDevice.BOND_BONDING) return
            listener?.onBondStateChanged(state == BluetoothDevice.BOND_BONDED)
        }
    }

    private val callback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (g !== gatt) return
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                listener?.onConnected()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                close()
                listener?.onDisconnected(status)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                close()
                listener?.onDisconnected(status)
                return
            }
            val services = g.services.map { svc ->
                GattService(
                    svc.uuid,
                    svc.characteristics.map { ch ->
                        GattCharacteristic(ch.uuid, ch.properties)
                    }
                )
            }
            listener?.onServicesDiscovered(services)
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (g !== gatt) return
            listener?.onMtuChanged(mtu, status)
        }

        override fun onPhyRead(g: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) {
            if (g !== gatt) return
            listener?.onPhyChanged(txPhy, rxPhy, status)
        }

        override fun onPhyUpdate(g: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) {
            if (g !== gatt) return
            listener?.onPhyChanged(txPhy, rxPhy, status)
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            if (g !== gatt) return
            operations.completed()
            listener?.onDescriptorWritten(descriptor.characteristic.uuid, status)
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (g !== gatt) return
            operations.completed()
            listener?.onCharacteristicWritten(characteristic.uuid, status)
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            if (g !== gatt) return
            operations.completed()
            listener?.onCharacteristicRead(characteristic.uuid, value, status)
        }

        @Deprecated("Kept for API levels below 33")
        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            @Suppress("DEPRECATION")
            if (g !== gatt) return
            operations.completed()
            listener?.onCharacteristicRead(characteristic.uuid, characteristic.value ?: byteArrayOf(), status)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (g !== gatt) return
            listener?.onCharacteristicChanged(characteristic.uuid, value)
        }

        @Deprecated("Kept for API levels below 33")
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            @Suppress("DEPRECATION")
            if (g !== gatt) return
            listener?.onCharacteristicChanged(characteristic.uuid, characteristic.value ?: byteArrayOf())
        }
    }

    init {
        context.registerReceiver(
            bondReceiver,
            IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        )
    }

    fun release() {
        close()
        runCatching { context.unregisterReceiver(bondReceiver) }
    }

    override fun connect(address: String, autoConnect: Boolean): Boolean {
        close()
        val dev = runCatching { adapter?.getRemoteDevice(address) }.getOrNull() ?: return false
        device = dev
        gatt = runCatching {
            dev.connectGatt(context, autoConnect, callback, BluetoothDevice.TRANSPORT_LE)
        }.getOrNull()
        return gatt != null
    }

    override fun disconnect() {
        runCatching { gatt?.disconnect() }
        close()
    }

    private fun close() {
        val previous = gatt
        gatt = null
        operations.clear()
        runCatching { previous?.close() }
    }

    override fun discoverServices(): Boolean = runCatching { gatt?.discoverServices() == true }.getOrDefault(false)

    override fun requestMtu(mtu: Int): Boolean = runCatching { gatt?.requestMtu(mtu) == true }.getOrDefault(false)

    override fun requestPhy(txPhy: Int, rxPhy: Int): Boolean {
        val g = gatt ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        // 0 is the platform's "no preferred coding" option; the PHY values are
        // the platform constants (1M = 1, 2M = 2, coded = 3).
        return runCatching {
            g.setPreferredPhy(txPhy, rxPhy, 0)
            g.readPhy()
            true
        }.getOrDefault(false)
    }

    override fun setNotification(characteristic: UUID, enable: Boolean): Boolean {
        val g = gatt ?: return false
        val ch = g.getService(com.openpin.protocol.Op2Uuids.SERVICE)
            ?.getCharacteristic(characteristic) ?: return false
        return runCatching { g.setCharacteristicNotification(ch, enable) }.getOrDefault(false)
    }

    override fun writeDescriptor(
        characteristic: UUID,
        descriptor: UUID,
        value: ByteArray,
    ): Boolean {
        val g = gatt ?: return false
        val ch = g.getService(com.openpin.protocol.Op2Uuids.SERVICE)
            ?.getCharacteristic(characteristic) ?: return false
        val dsc = ch.getDescriptor(descriptor) ?: return false
        @Suppress("DEPRECATION")
        return operations.submit(
            start = {
                if (g !== gatt) false
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(dsc, value) == BluetoothStatusCodes.SUCCESS
                } else {
                    dsc.value = value
                    g.writeDescriptor(dsc)
                }
            },
            rejected = { listener?.onDescriptorWritten(characteristic, -1) },
        )
    }

    override fun writeCharacteristic(
        characteristic: UUID,
        value: ByteArray,
        writeType: Int,
    ): Boolean {
        val g = gatt ?: return false
        val ch = g.getService(com.openpin.protocol.Op2Uuids.SERVICE)
            ?.getCharacteristic(characteristic)
            ?: g.getService(com.openpin.protocol.Op2Uuids.DEVICE_INFORMATION)
                ?.getCharacteristic(characteristic)
            ?: return false
        @Suppress("DEPRECATION")
        return operations.submit(
            start = {
                if (g !== gatt) false
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeCharacteristic(ch, value, writeType) == BluetoothStatusCodes.SUCCESS
                } else {
                    ch.writeType = writeType
                    ch.value = value
                    g.writeCharacteristic(ch)
                }
            },
            rejected = { listener?.onCharacteristicWritten(characteristic, -1) },
        )
    }

    override fun readCharacteristic(characteristic: UUID): Boolean {
        val g = gatt ?: return false
        val ch = g.getService(com.openpin.protocol.Op2Uuids.SERVICE)
            ?.getCharacteristic(characteristic)
            ?: g.getService(com.openpin.protocol.Op2Uuids.DEVICE_INFORMATION)
                ?.getCharacteristic(characteristic)
            ?: g.getService(com.openpin.protocol.Op2Uuids.BATTERY)
                ?.getCharacteristic(characteristic)
            ?: return false
        return operations.submit(
            start = { g === gatt && g.readCharacteristic(ch) },
            rejected = { listener?.onCharacteristicRead(characteristic, byteArrayOf(), -1) },
        )
    }

    override fun isBonded(address: String): Boolean =
        runCatching { adapter?.getRemoteDevice(address)?.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)

    override fun createBond(address: String): Boolean =
        runCatching { adapter?.getRemoteDevice(address)?.createBond() == true }.getOrDefault(false)

    companion object {
        const val PHY_2M = GattPhy.LE_2M
        const val WRITE_DEFAULT = GattWriteType.DEFAULT
    }
}

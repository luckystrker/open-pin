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

    private var gatt: BluetoothGatt? = null
    private var device: BluetoothDevice? = null

    override val connected: Boolean
        get() = gatt != null

    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
            val state = intent.getIntExtra(
                BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR
            )
            listener?.onBondStateChanged(state == BluetoothDevice.BOND_BONDED)
        }
    }

    private val callback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                listener?.onConnected()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                close()
                listener?.onDisconnected(status)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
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
            listener?.onMtuChanged(mtu, status)
        }

        override fun onPhyUpdate(g: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) {
            listener?.onPhyChanged(txPhy, rxPhy, status)
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            listener?.onDescriptorWritten(descriptor.characteristic.uuid, status)
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            listener?.onCharacteristicWritten(characteristic.uuid, status)
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            listener?.onCharacteristicRead(characteristic.uuid, value, status)
        }

        @Deprecated("Kept for API levels below 33")
        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            @Suppress("DEPRECATION")
            listener?.onCharacteristicRead(characteristic.uuid, characteristic.value, status)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            listener?.onCharacteristicChanged(characteristic.uuid, value)
        }

        @Deprecated("Kept for API levels below 33")
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            @Suppress("DEPRECATION")
            listener?.onCharacteristicChanged(characteristic.uuid, characteristic.value)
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
        val dev = adapter?.getRemoteDevice(address) ?: return false
        device = dev
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            dev.connectGatt(context, autoConnect, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            dev.connectGatt(context, autoConnect, callback)
        }
        return gatt != null
    }

    override fun disconnect() {
        gatt?.disconnect()
    }

    private fun close() {
        gatt?.close()
        gatt = null
    }

    override fun discoverServices(): Boolean = gatt?.discoverServices() ?: false

    override fun requestMtu(mtu: Int): Boolean = gatt?.requestMtu(mtu) ?: false

    override fun requestPhy(txPhy: Int, rxPhy: Int): Boolean {
        val g = gatt ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        // 0 is the platform's "no preferred coding" option; the PHY values are
        // the platform constants (1M = 1, 2M = 2, coded = 3).
        g.setPreferredPhy(txPhy, rxPhy, 0)
        // setPreferredPhy only starts the procedure; readPhy makes sure the
        // result reaches onPhyUpdate even when the link already runs on 2M.
        g.readPhy()
        return true
    }

    override fun setNotification(characteristic: UUID, enable: Boolean): Boolean {
        val g = gatt ?: return false
        val ch = g.getService(com.openpin.protocol.Op2Uuids.SERVICE)
            ?.getCharacteristic(characteristic) ?: return false
        return g.setCharacteristicNotification(ch, enable)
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return g.writeDescriptor(dsc, value) == BluetoothStatusCodes.SUCCESS
        }
        @Suppress("DEPRECATION")
        dsc.value = value
        @Suppress("DEPRECATION")
        return g.writeDescriptor(dsc)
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return g.writeCharacteristic(
                ch, value, writeType
            ) == BluetoothStatusCodes.SUCCESS
        }
        @Suppress("DEPRECATION")
        ch.writeType = writeType
        @Suppress("DEPRECATION")
        ch.value = value
        @Suppress("DEPRECATION")
        return g.writeCharacteristic(ch)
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
        return g.readCharacteristic(ch)
    }

    override fun isBonded(address: String): Boolean =
        adapter?.getRemoteDevice(address)?.bondState == BluetoothDevice.BOND_BONDED

    override fun createBond(address: String): Boolean =
        adapter?.getRemoteDevice(address)?.createBond() ?: false

    companion object {
        const val PHY_2M = GattPhy.LE_2M
        const val WRITE_DEFAULT = GattWriteType.DEFAULT
    }
}

package com.openpin.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import com.openpin.protocol.Op2Uuids

/** One advertising pin seen by the scanner. */
data class DiscoveredPin(
    val address: String,
    val name: String?,
    val rssi: Int,
    val bonded: Boolean,
)

/**
 * Scans for pins and filters on the v2 service UUID, so an unrelated BLE
 * device never reaches the pairing screen.
 */
@SuppressLint("MissingPermission")
class PinScanner(private val context: Context) {

    private val adapter =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private var callback: ScanCallback? = null

    val isBluetoothEnabled: Boolean get() = adapter?.isEnabled == true

    fun start(onResult: (DiscoveredPin) -> Unit, onError: (Int) -> Unit) {
        DemoMode.pins()?.let { pins ->
            pins.forEach(onResult)
            return
        }
        val scanner = adapter?.bluetoothLeScanner ?: run {
            onError(-1)
            return
        }
        stop()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                onResult(result.toPin())
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { onResult(it.toPin()) }
            }

            override fun onScanFailed(errorCode: Int) {
                onError(errorCode)
            }
        }
        callback = cb
        val filters = listOf(
            ScanFilter.Builder()
                .setServiceUuid(ParcelUuid(Op2Uuids.SERVICE))
                .build()
        )
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(filters, settings, cb)
    }

    fun stop() {
        val cb = callback ?: return
        adapter?.bluetoothLeScanner?.stopScan(cb)
        callback = null
    }

    private fun ScanResult.toPin() = DiscoveredPin(
        address = device.address,
        name = device.name ?: scanRecord?.deviceName,
        rssi = rssi,
        bonded = device.bondState == android.bluetooth.BluetoothDevice.BOND_BONDED,
    )
}

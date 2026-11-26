package com.example.track.beacon

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.example.track.Config

/**
 * BLE-скан из BeaconTracker без пресетов: всегда только iBeacon
 * (аппаратный фильтр в чипе) и только метки из Config.TARGET_MINORS.
 */
class BleScanner(
    context: Context,
    private val onBeacon: (minor: Int, mac: String, name: String?, rssi: Int) -> Unit,
    private val onAnyPacket: () -> Unit,
    private val onError: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager?
    private var activeScanner: BluetoothLeScanner? = null

    val isScanning: Boolean get() = activeScanner != null

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { handle(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            activeScanner = null
            onError("Ошибка BLE-скана: код $errorCode")
        }
    }

    private fun handle(r: ScanResult) {
        onAnyPacket()
        val b = IBeaconParser.parse(r) ?: return
        if (b.minor !in Config.TARGET_MINORS) return
        // scanRecord.deviceName не требует BLUETOOTH_CONNECT, в отличие от device.name
        onBeacon(b.minor, r.device.address, r.scanRecord?.deviceName, r.rssi)
    }

    fun isBluetoothOn(): Boolean = manager?.adapter?.isEnabled == true

    private fun hasScanPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED

    /** true — скан запущен. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (activeScanner != null) return true
        if (!hasScanPermission()) {
            onError("Нет разрешения на Bluetooth-скан")
            return false
        }
        val adapter = manager?.adapter
        if (adapter == null || !adapter.isEnabled) return false
        val scanner = adapter.bluetoothLeScanner ?: return false

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .setNumOfMatches(ScanSettings.MATCH_NUM_MAX_ADVERTISEMENT)
            .setReportDelay(0L)
            .build()
        // Фильтр в чипе: только iBeacon-пакеты (0x02 0x15). Без фильтра Android
        // не отдаёт результаты при выключенном экране.
        val filters = listOf(
            ScanFilter.Builder()
                .setManufacturerData(
                    Config.IBEACON_COMPANY_ID,
                    byteArrayOf(0x02, 0x15),
                    byteArrayOf(0xFF.toByte(), 0xFF.toByte())
                )
                .build()
        )
        return try {
            scanner.startScan(filters, settings, callback)
            activeScanner = scanner
            true
        } catch (e: Exception) {
            onError("BLE-скан не запустился: ${e.message}")
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        val s = activeScanner ?: return
        activeScanner = null
        try {
            s.stopScan(callback)
        } catch (_: Exception) {
            // BT могли выключить — стопать уже нечего
        }
    }
}

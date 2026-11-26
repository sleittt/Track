package com.example.track.beacon

import android.bluetooth.le.ScanResult
import com.example.track.Config

data class IBeaconData(val uuid: String, val major: Int, val minor: Int, val txPower: Int)

/** Разбор iBeacon из manufacturer-данных Apple (0x004C). */
object IBeaconParser {
    fun parse(result: ScanResult): IBeaconData? {
        val data = result.scanRecord?.getManufacturerSpecificData(Config.IBEACON_COMPANY_ID)
            ?: return null
        if (data.size < 23 || data[0] != 0x02.toByte() || data[1] != 0x15.toByte()) return null

        val uuid = StringBuilder()
        for (i in 0 until 16) {
            uuid.append(String.format("%02X", data[2 + i]))
            if (i == 3 || i == 5 || i == 7 || i == 9) uuid.append('-')
        }
        val major = ((data[18].toInt() and 0xFF) shl 8) or (data[19].toInt() and 0xFF)
        val minor = ((data[20].toInt() and 0xFF) shl 8) or (data[21].toInt() and 0xFF)
        return IBeaconData(uuid.toString(), major, minor, data[22].toInt())
    }
}

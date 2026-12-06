package com.openpin.protocol

import java.util.UUID

/** The v2 GATT contract: service and characteristic identifiers. */
object Op2Uuids {

    val SERVICE: UUID = UUID.fromString("F000AA00-0451-4000-B000-000000000000")

    /** AA01 - notify, pin -> phone, 244-byte audio frames. */
    val AUDIO: UUID = UUID.fromString("F000AA01-0451-4000-B000-000000000000")

    /** AA02 - write + notify, both directions, JSON control envelopes. */
    val CONTROL: UUID = UUID.fromString("F000AA02-0451-4000-B000-000000000000")

    /** AA03 - write-without-response + notify, phone -> pin, speaker PCM. */
    val TTS: UUID = UUID.fromString("F000AA03-0451-4000-B000-000000000000")

    /** AA04 - read + notify, pin -> phone, 16-byte status struct. */
    val STATUS: UUID = UUID.fromString("F000AA04-0451-4000-B000-000000000000")

    /** AA05 - write + notify, offline sync frames. */
    val SYNC: UUID = UUID.fromString("F000AA05-0451-4000-B000-000000000000")

    /** AA06 - write, phone -> pin, the 32-byte app token. */
    val TOKEN: UUID = UUID.fromString("F000AA06-0451-4000-B000-000000000000")

    /** AA07 - write, phone -> pin, provisioning JSON. */
    val PROVISION: UUID = UUID.fromString("F000AA07-0451-4000-B000-000000000000")

    /** Client Characteristic Configuration descriptor. */
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

    /** SIG Device Information Service. */
    val DEVICE_INFORMATION: UUID = UUID.fromString("0000180A-0000-1000-8000-00805F9B34FB")

    /** SIG Battery Service. */
    val BATTERY: UUID = UUID.fromString("0000180F-0000-1000-8000-00805F9B34FB")

    val BATTERY_LEVEL: UUID = UUID.fromString("00002A19-0000-1000-8000-00805F9B34FB")
    val DIS_MANUFACTURER: UUID = UUID.fromString("00002A29-0000-1000-8000-00805F9B34FB")
    val DIS_MODEL: UUID = UUID.fromString("00002A24-0000-1000-8000-00805F9B34FB")
    val DIS_FIRMWARE: UUID = UUID.fromString("00002A26-0000-1000-8000-00805F9B34FB")

    /** Every characteristic that carries a CCCD in this contract. */
    val NOTIFY_CHARACTERISTICS: List<UUID> =
        listOf(AUDIO, CONTROL, TTS, STATUS, SYNC)
}

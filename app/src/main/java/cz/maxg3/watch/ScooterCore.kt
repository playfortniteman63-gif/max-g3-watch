package cz.maxg3.watch

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import java.util.UUID

data class FoundScooter(
    val address: String,
    val rawName: String,
    val modelName: String
)

fun detectScooterModel(name: String): String {
    val upper = name.uppercase()
    return when {
        upper.contains("G3") || upper.contains("MAX G3") || upper.contains("N4GSD") -> "Ninebot MAX G3"
        upper.contains("G2") || upper.contains("MAX G2") || upper.contains("N4G2") -> "Ninebot MAX G2"
        upper.contains("G30") || upper.contains("N4G") || upper.contains("MAX") -> "Ninebot G30 Max"
        upper.contains("F3") -> "Ninebot F3"
        upper.contains("F2") -> "Ninebot F2"
        upper.contains("ZT3") || upper.contains("U2") -> "Ninebot ZT3 Pro"
        upper.contains("GT3") -> "Ninebot GT3"
        upper.contains("NB") || upper.contains("NINEBOT") || upper.contains("SEGWAY") -> "Segway-Ninebot ($name)"
        upper.contains("MI ") || upper.contains("XIAOMI") || upper.contains("M365") -> "Xiaomi Scooter"
        else -> name
    }
}

fun isLikelyScooter(rawName: String): Boolean {
    val upper = rawName.uppercase()
    return upper.contains("NB") || upper.contains("NINEBOT") ||
            upper.contains("SEGWAY") || upper.contains("G3") || upper.contains("G2") ||
            upper.contains("G30") || upper.contains("F2") || upper.contains("F3") ||
            upper.contains("ZT3") || upper.contains("GT3") || upper.contains("XIAOMI") ||
            upper.contains("M365") || upper.contains("MAX") || upper.contains("N4G")
}

// --- VEXORA LITE (TEA dešifrování + checksum + detekce firmwaru) ---
object VexoraLite {
    private const val DELTA = 0x9E3779B9u
    private const val ROUNDS = 32
    private val KEY = byteArrayOf(
        254.toByte(), 128.toByte(), 28, 178.toByte(),
        209.toByte(), 239.toByte(), 65, 166.toByte(),
        164.toByte(), 23, 49, 245.toByte(),
        160.toByte(), 104, 36, 240.toByte()
    )

    private fun rdU32(b: ByteArray, o: Int): UInt =
        ((b[o].toInt() and 0xFF) or
                ((b[o + 1].toInt() and 0xFF) shl 8) or
                ((b[o + 2].toInt() and 0xFF) shl 16) or
                ((b[o + 3].toInt() and 0xFF) shl 24)).toUInt()

    private fun wrU32(b: ByteArray, o: Int, v: UInt) {
        b[o] = (v and 0xFFu).toByte()
        b[o + 1] = ((v shr 8) and 0xFFu).toByte()
        b[o + 2] = ((v shr 16) and 0xFFu).toByte()
        b[o + 3] = ((v shr 24) and 0xFFu).toByte()
    }

    private fun words(kb: ByteArray) = uintArrayOf(rdU32(kb, 0), rdU32(kb, 4), rdU32(kb, 8), rdU32(kb, 12))

    private fun rotate(k: UIntArray): UIntArray {
        val b = ByteArray(16)
        wrU32(b, 0, k[0]); wrU32(b, 4, k[1]); wrU32(b, 8, k[2]); wrU32(b, 12, k[3])
        for (i in 0 until 16) b[i] = ((b[i].toInt() + i) and 0xFF).toByte()
        return words(b)
    }

    private fun decBlock(yIn: UInt, zIn: UInt, k: UIntArray): Pair<UInt, UInt> {
        var y = yIn
        var z = zIn
        var s = DELTA * ROUNDS.toUInt()
        for (i in 0 until ROUNDS) {
            z -= ((y shl 4) + k[2]) xor (y + s) xor ((y shr 5) + k[3])
            y -= ((z shl 4) + k[0]) xor (z + s) xor ((z shr 5) + k[1])
            s -= DELTA
        }
        return y to z
    }

    fun decrypt(enc: ByteArray): ByteArray {
        var k = words(KEY)
        var lo = 0u
        var hi = 0u
        var proc = 0
        val out = ByteArray(enc.size)
        var i = 0
        while (i + 8 <= enc.size) {
            if (proc == 1024) {
                k = rotate(k)
                proc = 0
            }
            val c0 = rdU32(enc, i)
            val c1 = rdU32(enc, i + 4)
            val (d0, d1) = decBlock(c0, c1, k)
            wrU32(out, i, d0 xor lo)
            wrU32(out, i + 4, d1 xor hi)
            lo = c0
            hi = c1
            proc += 8
            i += 8
        }
        return out
    }

    fun checksum(data: ByteArray): UInt {
        var s = 0u
        var i = 0
        while (i + 4 <= data.size) {
            s += rdU32(data, i)
            i += 4
        }
        val swp = ((s shr 16) and 0xFFFFu) or ((s and 0xFFFFu) shl 16)
        return swp xor 0xFFFFFFFFu
    }

    private fun asciiAt(buf: ByteArray, off: Int, s: String): Boolean {
        if (off + s.length > buf.size) return false
        for (i in s.indices) if ((buf[off + i].toInt() and 0xFF) != s[i].code) return false
        return true
    }

    fun inspectFirmware(raw: ByteArray): String {
        val markers = listOf(
            "SCOOTER_VCU_xxG3" to "VCU • Ninebot G3",
            "SCOOTER_VCU_xxF3" to "VCU • Ninebot F3",
            "SCOOTER_VCU_xxU2" to "VCU • Ninebot ZT3",
            "SCOOTER_MCU_0001" to "MCU • Scooter"
        )
        for ((m, label) in markers) {
            if (asciiAt(raw, 1024, m)) return "$label (plain, ${raw.size} B)"
        }
        if (raw.size >= 1040 && raw.size % 8 == 0) {
            val dec = decrypt(raw)
            val body = if (dec.size > 4) dec.copyOfRange(0, dec.size - 4) else dec
            val ckOk = if (dec.size > 4) checksum(body) == rdU32(dec, dec.size - 4) else false
            for ((m, label) in markers) {
                if (asciiAt(body, 1024, m)) {
                    val status = if (ckOk) "OK" else "BAD CKSUM"
                    return "$label (TEA, $status)"
                }
            }
        }
        return "Neznámý soubor (${raw.size} B)"
    }
}

// --- REÁLNÝ BLE GATT KLIENT (Ninebot / Nordic UART Service) ---
@SuppressLint("MissingPermission")
class ScooterBleClient(
    private val context: Context,
    private val onStatusChange: (String) -> Unit
) {
    private val uartService = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    private val rxCharUuid = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")

    private var gatt: BluetoothGatt? = null
    private var rxChar: BluetoothGattCharacteristic? = null

    fun connect(address: String) {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val device = manager?.adapter?.getRemoteDevice(address) ?: return
        onStatusChange("Připojuji GATT...")
        gatt = device.connectGatt(context, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    onStatusChange("Hledám služby...")
                    g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    rxChar = null
                    onStatusChange("Odpojeno")
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                rxChar = g.getService(uartService)?.getCharacteristic(rxCharUuid)
                onStatusChange(if (rxChar != null) "BLE Ready" else "Chybí UART služba")
            }
        })
    }

    fun sendRaw(bytes: ByteArray): Boolean {
        val c = rxChar ?: return false
        val g = gatt ?: return false
        c.value = bytes
        return g.writeCharacteristic(c)
    }

    fun disconnect() {
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Exception) {}
        gatt = null
        rxChar = null
    }
}

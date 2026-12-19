package com.saulet.picontroller.net

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL

/** Una Pi encontrada en la red de casa o por Bluetooth. */
data class FoundPi(
    val hostname: String,
    val name: String,
    val model: String,
    val port: Int,
    val lanIp: String?,
    val tailscaleIp: String?,
    val viaWifi: Boolean = false,
    val viaBluetooth: Boolean = false,
    val pairing: Boolean = true,
) {
    /** Une lo que se sabe de la misma Pi por las dos vías. */
    fun merge(o: FoundPi) = copy(
        name = if (name.isBlank() || name == hostname) o.name.ifBlank { name } else name,
        model = model.ifBlank { o.model },
        lanIp = lanIp ?: o.lanIp,
        tailscaleIp = tailscaleIp ?: o.tailscaleIp,
        viaWifi = viaWifi || o.viaWifi,
        viaBluetooth = viaBluetooth || o.viaBluetooth,
        pairing = pairing && o.pairing,
    )
}

object Discovery {
    private const val DISCOVERY_PORT = 8766
    private val MAGIC = "SAULET_DISCOVER?".toByteArray()
    private const val COMPANY_ID = 0xFFFF

    /** Busca por Wi-Fi: manda un aviso a toda la red y recoge las respuestas durante [durationMs]. */
    suspend fun wifi(context: Context, durationMs: Long = 4_000, onFound: (FoundPi) -> Unit) =
        withContext(Dispatchers.IO) {
            val targets = broadcastAddresses(context) + InetAddress.getByName("255.255.255.255")
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 400
                val end = System.currentTimeMillis() + durationMs
                var nextSend = 0L
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < end) {
                    if (System.currentTimeMillis() >= nextSend) {
                        targets.forEach { t ->
                            try {
                                sock.send(DatagramPacket(MAGIC, MAGIC.size, t, DISCOVERY_PORT))
                            } catch (_: Exception) {
                            }
                        }
                        nextSend = System.currentTimeMillis() + 1_500
                    }
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        sock.receive(p)
                        val found = parseIdentity(String(p.data, 0, p.length, Charsets.UTF_8), p.address.hostAddress)
                        if (found != null) withContext(Dispatchers.Main) { onFound(found.copy(viaWifi = true)) }
                    } catch (_: SocketTimeoutException) {
                    }
                }
            }
        }

    private fun parseIdentity(text: String, senderIp: String?): FoundPi? = try {
        val o = JSONObject(text)
        if (o.optString("agent") != "saulet-pi") null else {
            val lan = o.optJSONArray("lan_ips")
            val lanIps = if (lan == null) emptyList() else (0 until lan.length()).map { lan.getString(it) }
            val hostname = o.optString("hostname")
            FoundPi(
                hostname = hostname,
                name = o.optString("name", hostname),
                model = o.optString("model"),
                port = o.optInt("port", 8765),
                // La IP desde la que contestó es la que seguro se ve desde el móvil.
                lanIp = senderIp?.takeIf { it in lanIps } ?: lanIps.firstOrNull() ?: senderIp,
                tailscaleIp = o.optString("tailscale_ip").takeIf { it.isNotBlank() && it != "null" },
                pairing = o.optBoolean("pairing", true),
            )
        }
    } catch (_: Exception) {
        null
    }

    private fun broadcastAddresses(context: Context): List<InetAddress> {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return emptyList()
        return lp.linkAddresses.mapNotNull { la ->
            val a = la.address as? Inet4Address ?: return@mapNotNull null
            val prefix = la.prefixLength
            if (prefix !in 1..30) return@mapNotNull null
            val ip = a.address.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }
            val mask = (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
            val bc = (ip and mask) or (mask.inv() and 0xFFFFFFFFL)
            InetAddress.getByAddress(ByteArray(4) { i -> ((bc shr (24 - 8 * i)) and 0xFF).toByte() })
        }
    }

    /** Estado del Bluetooth del móvil. */
    enum class BtState { READY, OFF, MISSING }

    fun bluetoothState(context: Context): BtState {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return BtState.MISSING
        return if (adapter.isEnabled) BtState.READY else BtState.OFF
    }

    /** Busca por Bluetooth (BLE) la señal de las Pi durante [durationMs]. Necesita los permisos ya dados. */
    @SuppressLint("MissingPermission")
    suspend fun bluetooth(context: Context, durationMs: Long = 10_000, onFound: (FoundPi) -> Unit) {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (!adapter.isEnabled) return
        val scanner = adapter.bluetoothLeScanner ?: return
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val record = result.scanRecord ?: return
                val data = record.getManufacturerSpecificData(COMPANY_ID) ?: return
                parseBle(data, record.deviceName)?.let(onFound)
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, callback)
        try {
            delay(durationMs)
        } finally {
            try {
                scanner.stopScan(callback)
            } catch (_: Exception) {
            }
        }
    }

    /** Formato: "SP" | versión | puerto (2) | IP local (4) | IP Tailscale (4). */
    private fun parseBle(d: ByteArray, name: String?): FoundPi? {
        if (d.size < 13 || d[0] != 'S'.code.toByte() || d[1] != 'P'.code.toByte()) return null
        val port = ((d[3].toInt() and 0xFF) shl 8) or (d[4].toInt() and 0xFF)
        fun ip(off: Int): String? {
            val parts = (0 until 4).map { d[off + it].toInt() and 0xFF }
            return if (parts.all { it == 0 }) null else parts.joinToString(".")
        }
        val host = name.orEmpty()
        return FoundPi(
            hostname = host,
            name = host,
            model = "",
            port = port,
            lanIp = ip(5),
            tailscaleIp = ip(9),
            viaBluetooth = true,
        )
    }

    /** Pide a la Pi su identidad completa (nombre entero, modelo) por la red, sin token. */
    suspend fun identity(ip: String, port: Int): FoundPi? = withContext(Dispatchers.IO) {
        try {
            val conn = URL("http://$ip:$port/api/identity").openConnection() as HttpURLConnection
            conn.connectTimeout = 3_000
            conn.readTimeout = 3_000
            try {
                if (conn.responseCode != 200) null
                else parseIdentity(conn.inputStream.bufferedReader().use { it.readText() }, ip)
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }
}

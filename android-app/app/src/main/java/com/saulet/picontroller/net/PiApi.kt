package com.saulet.picontroller.net

import android.net.Uri
import com.saulet.picontroller.data.PiDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

class ApiException(message: String) : Exception(message)

data class ServiceState(val name: String, val state: String)

data class PiStatus(
    val name: String,
    val hostname: String,
    val model: String,
    val os: String,
    val kernel: String,
    val agentVersion: String,
    val uptimeS: Long,
    val cpuPercent: Double,
    val cpuPerCore: List<Double>,
    val load: List<Double>,
    val tempC: Double?,
    val memTotal: Long,
    val memUsed: Long,
    val memPercent: Double,
    val swapTotal: Long,
    val swapUsed: Long,
    val diskTotal: Long,
    val diskUsed: Long,
    val diskPercent: Double,
    val ips: List<String>,
    val warnings: List<String>,
    val services: List<ServiceState>,
)

data class PiAction(val id: String, val label: String, val confirm: Boolean, val group: String)

data class ActionResult(val ok: Boolean, val code: Int?, val output: String)

data class FileEntry(val name: String, val isDir: Boolean, val size: Long, val mtime: Long)

data class PairResult(val token: String, val name: String, val hostname: String, val tailscaleIp: String?)

data class DirListing(val path: String, val root: String, val entries: List<FileEntry>)

/** Cliente de la API del agente que corre en cada Pi. */
class PiApi(private val pi: PiDevice) {

    /** Direcciones de la Pi, empezando por la última que funcionó. */
    private fun orderedHosts(): List<String> {
        val all = listOf(pi.host, pi.altHost).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val good = lastGood[pi.id]
        return if (good != null && good in all) listOf(good) + (all - good) else all
    }

    private fun baseUrl(): String {
        val h = currentHost.get() ?: pi.host.trim()
        val host = if (h.contains(':') && !h.startsWith("[")) "[$h]" else h
        return "http://$host:${pi.port}"
    }

    private fun open(
        method: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        readTimeoutMs: Int = 15_000,
    ): HttpURLConnection {
        val qs = if (query.isEmpty()) "" else
            "?" + query.entries.joinToString("&") { "${Uri.encode(it.key)}=${Uri.encode(it.value)}" }
        val conn = URL(baseUrl() + path + qs).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 5_000
        conn.readTimeout = readTimeoutMs
        conn.setRequestProperty("Authorization", "Bearer ${pi.token.trim()}")
        conn.setRequestProperty("Accept", "application/json")
        return conn
    }

    private fun readJson(conn: HttpURLConnection): JSONObject {
        try {
            val code = conn.responseCode
            val stream = if (code < 400) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = try {
                JSONObject(text)
            } catch (e: Exception) {
                throw ApiException("Respuesta no válida (HTTP $code)")
            }
            if (code >= 400) throw ApiException(json.optString("error", "Error HTTP $code"))
            return json
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        val hosts = orderedHosts()
        var failure: Exception? = null
        for (h in hosts) {
            currentHost.set(h)
            try {
                val result = block()
                lastGood[pi.id] = h
                return@withContext result
            } catch (e: java.io.IOException) {
                // Si no llega a conectar, la petición no salió: se puede probar la otra dirección.
                if (!isConnectFailure(e)) throw friendly(e)
                failure = e
            } catch (e: ApiException) {
                throw e
            } finally {
                currentHost.remove()
            }
        }
        throw friendly(failure ?: java.io.IOException("Sin dirección"))
    }

    private fun isConnectFailure(e: java.io.IOException): Boolean = when (e) {
        is java.net.ConnectException, is java.net.UnknownHostException, is java.net.NoRouteToHostException -> true
        is java.net.SocketTimeoutException -> e.message?.contains("connect", ignoreCase = true) == true
        else -> false
    }

    private fun friendly(e: Exception): Exception = when (e) {
        is ApiException -> e
        is java.net.SocketTimeoutException ->
            ApiException("Sin respuesta (tiempo agotado). Fuera de casa, activa Tailscale en el móvil.")
        is java.net.ConnectException ->
            ApiException("No se puede conectar. ¿Está encendida y con el agente en marcha?")
        is java.net.UnknownHostException ->
            ApiException("No encuentro \"${pi.host}\". Revisa la dirección o activa Tailscale en el móvil.")
        else -> ApiException("Error de red: ${e.message ?: e.javaClass.simpleName}")
    }

    suspend fun status(): PiStatus = io {
        val o = readJson(open("GET", "/api/status"))
        val mem = o.getJSONObject("memory")
        val disk = o.getJSONObject("disk")
        val thr = o.optJSONObject("throttled")
        PiStatus(
            name = o.optString("name"),
            hostname = o.optString("hostname"),
            model = o.optString("model"),
            os = o.optString("os"),
            kernel = o.optString("kernel"),
            agentVersion = o.optString("agent_version"),
            uptimeS = o.optLong("uptime_s"),
            cpuPercent = o.optDouble("cpu_percent", 0.0),
            cpuPerCore = doubles(o.optJSONArray("cpu_per_core")),
            load = doubles(o.optJSONArray("load")),
            tempC = if (o.isNull("temp_c")) null else o.optDouble("temp_c"),
            memTotal = mem.optLong("total"),
            memUsed = mem.optLong("used"),
            memPercent = mem.optDouble("percent", 0.0),
            swapTotal = mem.optLong("swap_total"),
            swapUsed = mem.optLong("swap_used"),
            diskTotal = disk.optLong("total"),
            diskUsed = disk.optLong("used"),
            diskPercent = disk.optDouble("percent", 0.0),
            ips = strings(o.optJSONArray("ips")),
            warnings = strings(thr?.optJSONArray("warnings")),
            services = o.optJSONArray("services")?.let { arr ->
                (0 until arr.length()).map {
                    val s = arr.getJSONObject(it)
                    ServiceState(s.optString("name"), s.optString("state"))
                }
            } ?: emptyList(),
        )
    }

    suspend fun actions(): List<PiAction> = io {
        val arr = readJson(open("GET", "/api/actions")).getJSONArray("actions")
        (0 until arr.length()).map {
            val a = arr.getJSONObject(it)
            PiAction(a.getString("id"), a.optString("label", a.getString("id")),
                a.optBoolean("confirm"), a.optString("group"))
        }
    }

    suspend fun runAction(id: String): ActionResult = io {
        val conn = open("POST", "/api/actions/" + Uri.encode(id), readTimeoutMs = 190_000)
        conn.doOutput = true
        conn.setFixedLengthStreamingMode(0)
        conn.outputStream.close()
        val o = readJson(conn)
        ActionResult(o.optBoolean("ok"), if (o.isNull("code")) null else o.optInt("code"), o.optString("output"))
    }

    suspend fun list(path: String): DirListing = io {
        val o = readJson(open("GET", "/api/files", mapOf("path" to path)))
        val arr = o.getJSONArray("entries")
        DirListing(
            path = o.optString("path"),
            root = o.optString("root"),
            entries = (0 until arr.length()).map {
                val e = arr.getJSONObject(it)
                FileEntry(e.getString("name"), e.optBoolean("dir"), e.optLong("size"), e.optLong("mtime"))
            },
        )
    }

    /** Descarga un archivo de la Pi y lo escribe en [out]. */
    suspend fun download(path: String, out: OutputStream, onProgress: (Long, Long) -> Unit) = io {
        val conn = open("GET", "/api/files/download", mapOf("path" to path), readTimeoutMs = 60_000)
        try {
            if (conn.responseCode >= 400) {
                readJson(conn) // lanza ApiException con el mensaje del servidor
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    onProgress(done, total)
                }
            }
            out.flush()
        } finally {
            conn.disconnect()
        }
    }

    /** Sube [input] a la carpeta [folder] de la Pi con el nombre [name]. */
    suspend fun upload(
        folder: String,
        name: String,
        input: InputStream,
        size: Long,
        onProgress: (Long, Long) -> Unit,
    ) = io {
        val conn = open("PUT", "/api/files/upload", mapOf("path" to folder, "name" to name), readTimeoutMs = 120_000)
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        if (size > 0) conn.setFixedLengthStreamingMode(size) else conn.setChunkedStreamingMode(64 * 1024)
        conn.outputStream.use { out ->
            val buf = ByteArray(64 * 1024)
            var done = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                done += n
                onProgress(done, size)
            }
        }
        readJson(conn)
        Unit
    }

    suspend fun mkdir(folder: String, name: String) = io {
        val conn = open("POST", "/api/files/mkdir", mapOf("path" to folder, "name" to name))
        conn.doOutput = true
        conn.setFixedLengthStreamingMode(0)
        conn.outputStream.close()
        readJson(conn)
        Unit
    }

    suspend fun delete(path: String) = io {
        readJson(open("DELETE", "/api/files", mapOf("path" to path)))
        Unit
    }

    companion object {
        private val currentHost = ThreadLocal<String>()
        private val lastGood = java.util.concurrent.ConcurrentHashMap<String, String>()

        /** Empareja con una Pi usando su código de 6 cifras. Devuelve la identidad con el token. */
        suspend fun pair(host: String, port: Int, code: String): PairResult = withContext(Dispatchers.IO) {
            val h = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
            val conn = URL("http://$h:$port/api/pair?code=${Uri.encode(code.trim())}").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 5_000
            conn.readTimeout = 15_000
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(0)
            try {
                conn.outputStream.close()
                val c = conn.responseCode
                val text = (if (c < 400) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val o = try { JSONObject(text) } catch (e: Exception) { throw ApiException("Respuesta no válida (HTTP $c)") }
                if (c >= 400) throw ApiException(o.optString("error", "Error HTTP $c"))
                PairResult(
                    token = o.getString("token"),
                    name = o.optString("name"),
                    hostname = o.optString("hostname"),
                    tailscaleIp = o.optString("tailscale_ip").takeIf { it.isNotBlank() && it != "null" },
                )
            } catch (e: java.io.IOException) {
                throw ApiException("No se puede conectar con la Pi: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun doubles(a: JSONArray?): List<Double> =
        if (a == null) emptyList() else (0 until a.length()).map { a.optDouble(it, 0.0) }

    private fun strings(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }
}

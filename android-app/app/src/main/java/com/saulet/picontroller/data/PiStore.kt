package com.saulet.picontroller.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Una Raspberry Pi guardada en la app.
 *
 * [hidden] guarda lo que has ocultado desde el móvil, con claves como
 * "status:temp", "card:ram", "tab:files", "action:reboot" o "service:ssh".
 */
data class PiDevice(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val host: String,
    val port: Int = 8765,
    val token: String,
    /** Segunda dirección (p. ej. la IP de casa si [host] es la de Tailscale). */
    val altHost: String = "",
    val hidden: Set<String> = emptySet(),
) {
    fun shows(key: String): Boolean = key !in hidden
}

/** Guarda la lista de Pis en las preferencias privadas de la app. */
class PiStore(context: Context) {
    private val prefs = context.getSharedPreferences("pis", Context.MODE_PRIVATE)

    fun load(): List<PiDevice> {
        val raw = prefs.getString("list", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val h = o.optJSONArray("hidden")
                PiDevice(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    host = o.getString("host"),
                    port = o.optInt("port", 8765),
                    token = o.getString("token"),
                    altHost = o.optString("altHost", ""),
                    hidden = if (h == null) emptySet() else (0 until h.length()).map { h.getString(it) }.toSet(),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(list: List<PiDevice>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("host", p.host)
                    .put("port", p.port)
                    .put("token", p.token)
                    .put("altHost", p.altHost)
                    .put("hidden", JSONArray(p.hidden.toList()))
            )
        }
        prefs.edit().putString("list", arr.toString()).apply()
    }
}

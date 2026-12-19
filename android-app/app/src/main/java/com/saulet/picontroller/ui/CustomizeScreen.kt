package com.saulet.picontroller.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.saulet.picontroller.data.PiDevice
import com.saulet.picontroller.net.PiAction
import com.saulet.picontroller.net.PiApi

/** Todo lo que se puede ocultar, con su clave y el texto que ve el usuario. */
object Visibility {
    val TABS = listOf(
        "tab:status" to "Estado",
        "tab:actions" to "Acciones",
        "tab:files" to "Archivos",
    )
    val CARD = listOf(
        "card:host" to "Dirección",
        "card:cpu" to "CPU",
        "card:temp" to "Temperatura",
        "card:ram" to "Memoria",
        "card:uptime" to "Tiempo encendida",
        "card:warnings" to "Avisos",
    )
    val STATUS = listOf(
        "status:warnings" to "Avisos (voltaje, calor)",
        "status:cpu" to "CPU",
        "status:cores" to "Uso por núcleo",
        "status:temp" to "Temperatura",
        "status:mem" to "Memoria",
        "status:swap" to "Swap",
        "status:disk" to "Disco",
        "status:model" to "Modelo",
        "status:os" to "Sistema",
        "status:kernel" to "Kernel",
        "status:hostname" to "Nombre de red",
        "status:uptime" to "Tiempo encendida",
        "status:load" to "Carga",
        "status:ips" to "IPs",
        "status:agent" to "Versión del agente",
        "status:services" to "Servicios",
    )
}

private sealed interface Item {
    data class Header(val title: String, val hint: String? = null) : Item
    data class Toggle(val key: String, val label: String, val locked: Boolean = false) : Item
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomizeScreen(pi: PiDevice, onChange: (PiDevice) -> Unit, onBack: () -> Unit) {
    var actions by remember { mutableStateOf<List<PiAction>?>(null) }
    var services by remember { mutableStateOf<List<String>?>(null) }
    var offline by remember { mutableStateOf(false) }

    LaunchedEffect(pi.id) {
        val api = PiApi(pi)
        try {
            actions = api.actions()
            services = api.status().services.map { it.name }
        } catch (e: Exception) {
            offline = true
        }
    }

    fun toggle(key: String, show: Boolean) {
        onChange(pi.copy(hidden = if (show) pi.hidden - key else pi.hidden + key))
    }

    val visibleTabs = Visibility.TABS.count { pi.shows(it.first) }
    val rows = buildList<Item> {
        add(Item.Header("Pestañas"))
        Visibility.TABS.forEach { (k, l) -> add(Item.Toggle(k, l, locked = pi.shows(k) && visibleTabs == 1)) }
        add(Item.Header("Tarjeta en la lista", "Lo que se ve de esta Pi en la pantalla principal"))
        Visibility.CARD.forEach { (k, l) -> add(Item.Toggle(k, l)) }
        add(Item.Header("Pestaña Estado"))
        Visibility.STATUS.forEach { (k, l) -> add(Item.Toggle(k, l)) }
        services?.takeIf { it.isNotEmpty() }?.let { list ->
            add(Item.Header("Servicios"))
            list.forEach { add(Item.Toggle("service:$it", it)) }
        }
        add(Item.Header("Botones de acciones"))
        actions?.forEach { add(Item.Toggle("action:${it.id}", it.label)) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Personalizar ${pi.name}") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
                },
                actions = {
                    TextButton(enabled = pi.hidden.isNotEmpty(), onClick = { onChange(pi.copy(hidden = emptySet())) }) {
                        Text("Mostrar todo")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            item {
                Text(
                    "Apaga lo que no quieras ver. Los cambios se guardan al momento y solo afectan a esta Pi.",
                    Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(rows) { row ->
                when (row) {
                    is Item.Header -> Column(Modifier.fillMaxWidth().padding(16.dp, 20.dp, 16.dp, 4.dp)) {
                        Text(row.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary)
                        row.hint?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (row.title == "Botones de acciones" && actions == null) {
                            Text(
                                if (offline) "La Pi no responde: conéctala para elegir sus botones." else "Cargando…",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    is Item.Toggle -> {
                        val shown = pi.shows(row.key)
                        val lockedHint: @Composable () -> Unit = { Text("Tiene que quedar al menos una pestaña") }
                        ListItem(
                            headlineContent = { Text(row.label) },
                            supportingContent = if (row.locked) lockedHint else null,
                            trailingContent = {
                                Switch(
                                    checked = shown,
                                    enabled = !row.locked,
                                    onCheckedChange = { toggle(row.key, it) },
                                )
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
            }
        }
    }
}

package com.saulet.picontroller.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.saulet.picontroller.data.PiDevice
import com.saulet.picontroller.net.PiApi
import com.saulet.picontroller.net.PiStatus
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(pi: PiDevice, onBack: () -> Unit, onCustomize: () -> Unit) {
    // La conexión solo cambia si cambian los datos de acceso, no al ocultar cosas.
    val api = remember(pi.host, pi.port, pi.token) { PiApi(pi) }
    val tabs = Visibility.TABS.filter { pi.shows(it.first) }.ifEmpty { Visibility.TABS.take(1) }
    var tabKey by rememberSaveable { mutableStateOf(tabs.first().first) }
    val current = if (tabs.any { it.first == tabKey }) tabKey else tabs.first().first

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(pi.name) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
                },
                actions = {
                    IconButton(onClick = onCustomize) { Icon(Icons.Default.Edit, "Personalizar lo que se ve") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (tabs.size > 1) {
                TabRow(selectedTabIndex = tabs.indexOfFirst { it.first == current }) {
                    tabs.forEach { (key, label) ->
                        Tab(selected = current == key, onClick = { tabKey = key }, text = { Text(label) })
                    }
                }
            }
            when (current) {
                "tab:status" -> StatusTab(api, pi)
                "tab:actions" -> ActionsTab(api, pi)
                else -> FilesTab(api)
            }
        }
    }
}

@Composable
private fun StatusTab(api: PiApi, pi: PiDevice) {
    var status by remember { mutableStateOf<PiStatus?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(api) {
        while (true) {
            try {
                status = api.status()
                error = null
            } catch (e: Exception) {
                error = e.message
            }
            delay(3_000)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        error?.let { ErrorCard(it) }
        val s = status
        if (s == null) {
            if (error == null) Text("Cargando…")
            return@Column
        }

        if (s.warnings.isNotEmpty() && pi.shows("status:warnings")) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Avisos de la Pi", fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer)
                    s.warnings.forEach { Text("• $it", color = MaterialTheme.colorScheme.onErrorContainer) }
                    Text("Suele deberse a la fuente de alimentación o a falta de refrigeración.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }

        val meters = listOf("status:cpu", "status:cores", "status:temp", "status:mem", "status:swap", "status:disk")
        if (meters.any { pi.shows(it) }) Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (pi.shows("status:cpu")) Meter("CPU", formatPercent(s.cpuPercent), s.cpuPercent / 100.0)
                if (s.cpuPerCore.size > 1 && pi.shows("status:cores")) {
                    Text(
                        "Núcleos: " + s.cpuPerCore.joinToString("  ") { formatPercent(it) },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (pi.shows("status:temp")) s.tempC?.let { t -> Meter("Temperatura", formatTemp(t), t / 85.0, warnAt = 70.0 / 85.0) }
                if (pi.shows("status:mem")) Meter("Memoria", "${formatBytes(s.memUsed)} de ${formatBytes(s.memTotal)}", s.memPercent / 100.0)
                if (s.swapTotal > 0 && pi.shows("status:swap")) {
                    Meter("Swap", "${formatBytes(s.swapUsed)} de ${formatBytes(s.swapTotal)}",
                        s.swapUsed.toDouble() / s.swapTotal)
                }
                if (pi.shows("status:disk")) Meter("Disco", "${formatBytes(s.diskUsed)} de ${formatBytes(s.diskTotal)}", s.diskPercent / 100.0)
            }
        }

        val info = listOf(
            Triple("status:model", "Modelo", s.model),
            Triple("status:os", "Sistema", s.os),
            Triple("status:kernel", "Kernel", s.kernel),
            Triple("status:hostname", "Nombre de red", s.hostname),
            Triple("status:uptime", "Encendida desde hace", formatUptime(s.uptimeS)),
            Triple("status:load", "Carga (1/5/15 min)", s.load.joinToString(" / ")),
            Triple("status:ips", "IPs", s.ips.joinToString("\n")),
            Triple("status:agent", "Agente", "v${s.agentVersion}"),
        ).filter { pi.shows(it.first) }
        if (info.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                info.forEach { (_, label, value) -> InfoRow(label, value) }
            }
        }

        val services = s.services.filter { pi.shows("service:${it.name}") }
        if (services.isNotEmpty() && pi.shows("status:services")) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Servicios", fontWeight = FontWeight.SemiBold)
                    services.forEach { sv ->
                        val ok = sv.state == "active"
                        InfoRow(sv.name, if (ok) "● en marcha" else "○ ${sv.state}",
                            valueColor = if (ok) Color(0xFF43A047) else MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun Meter(label: String, value: String, fraction: Double, warnAt: Double = 0.85) {
    val f = fraction.coerceIn(0.0, 1.0).toFloat()
    Column {
        Row(Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { f },
            modifier = Modifier.fillMaxWidth().height(8.dp),
            color = if (f >= warnAt) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String, valueColor: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(0.45f), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(0.55f), style = MaterialTheme.typography.bodyMedium, color = valueColor)
    }
}

@Composable
fun ErrorCard(message: String) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Text(message, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

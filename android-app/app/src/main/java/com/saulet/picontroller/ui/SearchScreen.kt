package com.saulet.picontroller.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.saulet.picontroller.data.PiDevice
import com.saulet.picontroller.net.Discovery
import com.saulet.picontroller.net.FoundPi
import com.saulet.picontroller.net.PiApi
import kotlinx.coroutines.launch

private fun samePi(a: FoundPi, b: FoundPi): Boolean =
    (a.lanIp != null && a.lanIp == b.lanIp) ||
        (a.tailscaleIp != null && a.tailscaleIp == b.tailscaleIp) ||
        (a.hostname.isNotBlank() && a.hostname == b.hostname)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(existing: List<PiDevice>, onAdd: (PiDevice) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val found = remember { mutableStateListOf<FoundPi>() }
    var wifiBusy by remember { mutableStateOf(false) }
    var btBusy by remember { mutableStateOf(false) }
    var btNote by remember { mutableStateOf<String?>(null) }
    var round by remember { mutableIntStateOf(0) }
    var pairing by remember { mutableStateOf<FoundPi?>(null) }

    fun add(f: FoundPi) {
        val i = found.indexOfFirst { samePi(it, f) }
        if (i >= 0) found[i] = found[i].merge(f) else found.add(f)
        // Por Bluetooth el nombre llega recortado: pedimos el resto a la Pi.
        if (f.viaBluetooth && f.model.isBlank()) {
            val ip = f.lanIp ?: f.tailscaleIp ?: return
            scope.launch {
                Discovery.identity(ip, f.port)?.let { full ->
                    val j = found.indexOfFirst { samePi(it, f) }
                    if (j >= 0) found[j] = full.merge(found[j]).copy(viaWifi = found[j].viaWifi, viaBluetooth = true)
                }
            }
        }
    }

    val btPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun startBluetooth() {
        when (Discovery.bluetoothState(context)) {
            Discovery.BtState.MISSING -> btNote = "Este móvil no tiene Bluetooth."
            Discovery.BtState.OFF -> btNote = "El Bluetooth del móvil está apagado. Enciéndelo y pulsa «Buscar otra vez»."
            Discovery.BtState.READY -> {
                btNote = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    "En este Android, la búsqueda por Bluetooth necesita la ubicación del móvil activada."
                } else null
                btBusy = true
                scope.launch {
                    try {
                        Discovery.bluetooth(context) { add(it) }
                    } catch (e: SecurityException) {
                        btNote = "Falta el permiso de Bluetooth."
                    } catch (e: Exception) {
                        btNote = "No se pudo buscar por Bluetooth: ${e.message}"
                    }
                    btBusy = false
                }
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.all { it }) startBluetooth()
        else btNote = "Sin permiso de Bluetooth: solo se busca por Wi‑Fi."
    }

    LaunchedEffect(round) {
        found.clear()
        btNote = null
        wifiBusy = true
        launch {
            try {
                Discovery.wifi(context) { add(it) }
            } catch (_: Exception) {
            }
            wifiBusy = false
        }
        val granted = btPermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (granted) startBluetooth() else permLauncher.launch(btPermissions)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Buscar Raspberry Pi") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
                },
                actions = {
                    IconButton(enabled = !wifiBusy && !btBusy, onClick = { round++ }) {
                        Icon(Icons.Default.Refresh, "Buscar otra vez")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SearchRow("Wi‑Fi (misma red)", wifiBusy)
                    SearchRow("Bluetooth", btBusy)
                    btNote?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (found.isEmpty() && !wifiBusy && !btBusy) {
                item {
                    Text(
                        "No he encontrado ninguna Pi. Comprueba que el móvil está en la misma Wi‑Fi, que el agente " +
                            "está instalado (systemctl status saulet-pi) y pulsa ↻ para buscar otra vez.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            items(found, key = { (it.lanIp ?: "") + "|" + it.hostname }) { f ->
                val added = existing.any { pi ->
                    listOfNotNull(f.lanIp, f.tailscaleIp).any { it == pi.host || it == pi.altHost }
                }
                FoundCard(f, added) { pairing = f }
            }
        }
    }

    pairing?.let { f ->
        PairDialog(
            found = f,
            onDismiss = { pairing = null },
            onPaired = { pi ->
                pairing = null
                onAdd(pi)
            },
        )
    }
}

@Composable
private fun SearchRow(label: String, busy: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        else Text("✓", color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(10.dp))
        Text(if (busy) "Buscando por $label…" else "Búsqueda por $label terminada",
            style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun FoundCard(f: FoundPi, added: Boolean, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(enabled = !added, onClick = onClick)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(f.name.ifBlank { f.hostname.ifBlank { "Raspberry Pi" } },
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (f.model.isNotBlank()) Text(f.model, style = MaterialTheme.typography.bodySmall)
            f.lanIp?.let { Text("En casa: $it", style = MaterialTheme.typography.bodySmall) }
            f.tailscaleIp?.let { Text("Tailscale: $it", style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (f.viaWifi) AssistChip(onClick = {}, label = { Text("Wi‑Fi") })
                if (f.viaBluetooth) AssistChip(onClick = {}, label = { Text("Bluetooth") })
            }
            Text(
                if (added) "Ya está en tu lista" else "Toca para añadirla",
                style = MaterialTheme.typography.labelLarge,
                color = if (added) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun PairDialog(found: FoundPi, onDismiss: () -> Unit, onPaired: (PiDevice) -> Unit) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val title = found.name.ifBlank { found.hostname.ifBlank { "Raspberry Pi" } }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Añadir $title") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!found.pairing) {
                    Text("Esta Pi tiene el emparejado con código desactivado. Añádela a mano con su token.")
                } else {
                    Text("Escribe el código de 6 cifras de esta Pi. Lo muestra el instalador, o en la Pi con el comando saulet-pi-info.")
                    OutlinedTextField(
                        value = code,
                        onValueChange = { v -> code = v.filter(Char::isDigit).take(6) },
                        label = { Text("Código") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    )
                    if (found.tailscaleIp == null) {
                        Text(
                            "Esta Pi no tiene Tailscale activo: de momento solo podrás usarla desde casa.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = found.pairing && code.length == 6 && !busy,
                onClick = {
                    val via = found.lanIp ?: found.tailscaleIp ?: return@TextButton
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val r = PiApi.pair(via, found.port, code)
                            val ts = r.tailscaleIp ?: found.tailscaleIp
                            val lan = found.lanIp
                            onPaired(
                                PiDevice(
                                    name = r.name.ifBlank { title },
                                    host = ts ?: lan ?: via,
                                    altHost = if (ts != null && lan != null) lan else "",
                                    port = found.port,
                                    token = r.token,
                                )
                            )
                        } catch (e: Exception) {
                            error = e.message
                        }
                        busy = false
                    }
                },
            ) { Text(if (busy) "Emparejando…" else "Añadir") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancelar") } },
    )
}

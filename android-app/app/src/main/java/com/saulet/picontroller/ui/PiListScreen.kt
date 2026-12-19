package com.saulet.picontroller.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.saulet.picontroller.R
import com.saulet.picontroller.data.PiDevice
import com.saulet.picontroller.net.PiApi
import com.saulet.picontroller.net.PiStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PiListScreen(
    pis: List<PiDevice>,
    onOpen: (PiDevice) -> Unit,
    onSave: (PiDevice) -> Unit,
    onCustomize: (PiDevice) -> Unit,
    onSearch: () -> Unit,
    onDelete: (PiDevice) -> Unit,
) {
    var editing by remember { mutableStateOf<PiDevice?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<PiDevice?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.ic_logo), contentDescription = null, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("Saulet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary)
                            Text("Pi Controller", style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onSearch) { Icon(Icons.Default.Search, "Buscar Raspberry Pi cerca") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Añadir Pi") },
            )
        },
    ) { padding ->
        if (pis.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(painterResource(R.drawable.ic_logo), contentDescription = null, modifier = Modifier.size(120.dp))
                Spacer(Modifier.height(16.dp))
                Text("Saulet Pi Controller", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                Text(
                    "Todavía no hay ninguna Pi.\n\nInstala el agente en cada Raspberry y búscalas por Wi‑Fi " +
                        "o Bluetooth. También puedes añadirlas a mano con «Añadir Pi».",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(20.dp))
                Button(onClick = onSearch) {
                    Icon(Icons.Default.Search, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Buscar Raspberry Pi")
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(pis, key = { it.id }) { pi ->
                    PiCard(
                        pi,
                        onClick = { onOpen(pi) },
                        onEdit = { editing = pi },
                        onCustomize = { onCustomize(pi) },
                        onDelete = { deleting = pi },
                    )
                }
            }
        }
    }

    if (adding || editing != null) {
        EditPiDialog(
            initial = editing,
            onDismiss = { adding = false; editing = null },
            onSave = { onSave(it); adding = false; editing = null },
        )
    }
    deleting?.let { pi ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("¿Quitar ${pi.name}?") },
            text = { Text("Solo se quita de la app. La Pi y el agente no cambian.") },
            confirmButton = { TextButton(onClick = { onDelete(pi); deleting = null }) { Text("Quitar") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PiCard(
    pi: PiDevice,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onCustomize: () -> Unit,
    onDelete: () -> Unit,
) {
    var status by remember(pi) { mutableStateOf<PiStatus?>(null) }
    var error by remember(pi) { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }

    LaunchedEffect(pi) {
        val api = PiApi(pi)
        while (true) {
            try {
                status = api.status()
                error = null
            } catch (e: Exception) {
                error = e.message
            }
            delay(5_000)
        }
    }

    Card(Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = { menu = true })) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            val online = status != null && error == null
            val dotColor = when {
                online -> Color(0xFF43A047)
                error != null -> MaterialTheme.colorScheme.error
                else -> Color.Gray
            }
            Box(Modifier.size(12.dp).background(dotColor, CircleShape))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(pi.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (pi.shows("card:host")) {
                    Text("${pi.host}:${pi.port}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(6.dp))
                val s = status
                when {
                    error != null -> Text(error ?: "", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error, maxLines = 2)
                    s != null -> {
                        val parts = buildList {
                            if (pi.shows("card:cpu")) add("CPU ${formatPercent(s.cpuPercent)}")
                            if (pi.shows("card:temp")) s.tempC?.let { add(formatTemp(it)) }
                            if (pi.shows("card:ram")) add("RAM ${formatPercent(s.memPercent)}")
                            if (pi.shows("card:uptime")) add("encendida ${formatUptime(s.uptimeS)}")
                        }
                        Text(if (parts.isEmpty()) "En línea" else parts.joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    else -> Text("Conectando…", style = MaterialTheme.typography.bodySmall)
                }
                if (s != null && s.warnings.isNotEmpty() && error == null && pi.shows("card:warnings")) {
                    Text("⚠ ${s.warnings.first()}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Opciones") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Editar") }, leadingIcon = { Icon(Icons.Default.Edit, null) },
                        onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("Personalizar") }, leadingIcon = { Icon(Icons.Default.Settings, null) },
                        onClick = { menu = false; onCustomize() })
                    DropdownMenuItem(text = { Text("Quitar") }, leadingIcon = { Icon(Icons.Default.Delete, null) },
                        onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun EditPiDialog(initial: PiDevice?, onDismiss: () -> Unit, onSave: (PiDevice) -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var altHost by remember { mutableStateOf(initial?.altHost ?: "") }
    var port by remember { mutableStateOf((initial?.port ?: 8765).toString()) }
    var token by remember { mutableStateOf(initial?.token ?: "") }
    var showToken by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun current(): PiDevice? {
        val p = port.toIntOrNull() ?: return null
        if (host.isBlank() || token.isBlank()) return null
        return (initial ?: PiDevice(name = "", host = "", token = "")).copy(
            name = name.ifBlank { host.trim() }, host = host.trim(), altHost = altHost.trim(), port = p,
            token = token.trim(),
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Añadir Pi" else "Editar Pi") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Nombre (p. ej. Pi 400)") }, singleLine = true)
                OutlinedTextField(host, { host = it }, label = { Text("Dirección Tailscale") },
                    placeholder = { Text("pi400 o 100.x.y.z") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(altHost, { altHost = it }, label = { Text("Dirección en casa (opcional)") },
                    placeholder = { Text("192.168.1.x") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(port, { port = it.filter(Char::isDigit) }, label = { Text("Puerto") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(
                    token, { token = it }, label = { Text("Token") }, singleLine = true,
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showToken = !showToken }) { Text(if (showToken) "Ocultar" else "Ver") }
                    },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        enabled = !testing && current() != null,
                        onClick = {
                            val pi = current() ?: return@TextButton
                            testing = true
                            testResult = null
                            scope.launch {
                                testResult = try {
                                    val s = PiApi(pi).status()
                                    "✓ Conectado: ${s.model}"
                                } catch (e: Exception) {
                                    "✗ ${e.message}"
                                }
                                testing = false
                            }
                        },
                    ) { Text(if (testing) "Probando…" else "Probar conexión") }
                }
                testResult?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall,
                        color = if (it.startsWith("✓")) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = current() != null, onClick = { current()?.let(onSave) }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

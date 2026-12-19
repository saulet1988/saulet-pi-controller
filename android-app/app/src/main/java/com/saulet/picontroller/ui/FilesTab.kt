package com.saulet.picontroller.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saulet.picontroller.net.DirListing
import com.saulet.picontroller.net.FileEntry
import com.saulet.picontroller.net.PiApi
import kotlinx.coroutines.launch

/** Una transferencia en curso (subida o descarga). */
private data class Transfer(val label: String, val done: Long, val total: Long)

@Composable
fun FilesTab(api: PiApi) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var path by rememberSaveable { mutableStateOf("") }
    var listing by remember { mutableStateOf<DirListing?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var transfer by remember { mutableStateOf<Transfer?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingDownload by remember { mutableStateOf<FileEntry?>(null) }
    var deleting by remember { mutableStateOf<FileEntry?>(null) }
    var newFolder by remember { mutableStateOf(false) }

    LaunchedEffect(api, path, reload) {
        loading = true
        try {
            listing = api.list(path)
            error = null
        } catch (e: Exception) {
            error = e.message
        }
        loading = false
    }

    // Atrás sube de carpeta antes de salir de la Pi.
    BackHandler(enabled = path.isNotEmpty()) { path = parentPath(path) }

    // ---- Descargar: el usuario elige dónde guardar ----
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        val entry = pendingDownload
        pendingDownload = null
        if (uri == null || entry == null) return@rememberLauncherForActivityResult
        val remote = joinPath(path, entry.name)
        scope.launch {
            transfer = Transfer("Descargando ${entry.name}", 0, entry.size)
            message = try {
                val out = context.contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("No se puede escribir en ese destino")
                out.use { stream ->
                    api.download(remote, stream) { d, t -> transfer = Transfer("Descargando ${entry.name}", d, t) }
                }
                "✓ ${entry.name} descargado"
            } catch (e: Exception) {
                "✗ ${e.message}"
            }
            transfer = null
        }
    }

    // ---- Subir: el usuario elige un archivo del móvil ----
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        var name = "archivo"
        var size = -1L
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val si = c.getColumnIndex(OpenableColumns.SIZE)
            if (c.moveToFirst()) {
                if (ni >= 0) name = c.getString(ni) ?: name
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
        val folder = path
        scope.launch {
            transfer = Transfer("Subiendo $name", 0, size)
            message = try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("No se puede leer el archivo")
                input.use { stream ->
                    api.upload(folder, name, stream, size) { d, t -> transfer = Transfer("Subiendo $name", d, t) }
                }
                reload++
                "✓ $name subido"
            } catch (e: Exception) {
                "✗ ${e.message}"
            }
            transfer = null
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Barra de ruta y botones
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(enabled = path.isNotEmpty(), onClick = { path = parentPath(path) }) {
                Icon(Icons.Default.KeyboardArrowUp, "Subir de carpeta")
            }
            Text(
                (listing?.root ?: "") + (if (path.isEmpty()) "" else "/$path"),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = { reload++ }) { Icon(Icons.Default.Refresh, "Recargar") }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(enabled = transfer == null, onClick = { openLauncher.launch(arrayOf("*/*")) }) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(6.dp))
                Text("Subir archivo")
            }
            OutlinedButton(onClick = { newFolder = true }) { Text("Nueva carpeta") }
        }

        transfer?.let { t ->
            Column(Modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
                val pct = if (t.total > 0) " · ${(100 * t.done / t.total)} %" else ""
                Text("${t.label} (${formatBytes(t.done)}$pct)", style = MaterialTheme.typography.bodySmall)
                if (t.total > 0) {
                    LinearProgressIndicator(progress = { t.done.toFloat() / t.total }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        message?.let {
            Text(
                it,
                Modifier.fillMaxWidth().clickable { message = null }.padding(16.dp, 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = if (it.startsWith("✓")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }
        error?.let { Box(Modifier.padding(16.dp)) { ErrorCard(it) } }
        if (loading && listing == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
        }
        HorizontalDivider(Modifier.padding(top = 4.dp))

        val entries = listing?.entries.orEmpty()
        LazyColumn(Modifier.fillMaxSize()) {
            if (listing != null && entries.isEmpty()) {
                item { Text("Carpeta vacía", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(entries, key = { it.name }) { e ->
                FileRow(
                    entry = e,
                    onOpen = {
                        if (e.isDir) {
                            path = joinPath(path, e.name)
                        } else if (transfer == null) {
                            pendingDownload = e
                            saveLauncher.launch(e.name)
                        }
                    },
                    onDelete = { deleting = e },
                )
            }
        }
    }

    deleting?.let { e ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("¿Borrar ${e.name}?") },
            text = { Text(if (e.isDir) "Solo se pueden borrar carpetas vacías." else "No se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        message = try {
                            api.delete(joinPath(path, e.name))
                            reload++
                            "✓ ${e.name} borrado"
                        } catch (ex: Exception) {
                            "✗ ${ex.message}"
                        }
                    }
                }) { Text("Borrar") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }

    if (newFolder) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newFolder = false },
            title = { Text("Nueva carpeta") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Nombre") }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    newFolder = false
                    val n = name.trim()
                    scope.launch {
                        message = try {
                            api.mkdir(path, n)
                            reload++
                            "✓ Carpeta $n creada"
                        } catch (ex: Exception) {
                            "✗ ${ex.message}"
                        }
                    }
                }) { Text("Crear") }
            },
            dismissButton = { TextButton(onClick = { newFolder = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun FileRow(entry: FileEntry, onOpen: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable(onClick = onOpen),
        leadingContent = { Text(if (entry.isDir) "📁" else "📄", style = MaterialTheme.typography.titleLarge) },
        headlineContent = { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                if (entry.isDir) formatDate(entry.mtime) else "${formatBytes(entry.size)} · ${formatDate(entry.mtime)}",
                style = MaterialTheme.typography.bodySmall,
            )
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Opciones") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (!entry.isDir) {
                        DropdownMenuItem(text = { Text("Descargar") }, onClick = { menu = false; onOpen() })
                    }
                    DropdownMenuItem(text = { Text("Borrar") }, onClick = { menu = false; onDelete() })
                }
            }
        },
    )
}

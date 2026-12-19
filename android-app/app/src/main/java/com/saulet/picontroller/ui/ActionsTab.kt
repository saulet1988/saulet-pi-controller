package com.saulet.picontroller.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.saulet.picontroller.data.PiDevice
import com.saulet.picontroller.net.ActionResult
import com.saulet.picontroller.net.PiAction
import com.saulet.picontroller.net.PiApi
import kotlinx.coroutines.launch

@Composable
fun ActionsTab(api: PiApi, pi: PiDevice) {
    var actions by remember { mutableStateOf<List<PiAction>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf<PiAction?>(null) }
    var result by remember { mutableStateOf<Pair<PiAction, ActionResult>?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(api, reload) {
        error = null
        try {
            actions = api.actions()
        } catch (e: Exception) {
            error = e.message
        }
    }

    fun run(a: PiAction) {
        running = a.id
        scope.launch {
            result = try {
                a to api.runAction(a.id)
            } catch (e: Exception) {
                a to ActionResult(false, null, e.message ?: "Error")
            }
            running = null
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        error?.let {
            ErrorCard(it)
            TextButton(onClick = { reload++ }) {
                Icon(Icons.Default.Refresh, null)
                Spacer(Modifier.width(6.dp))
                Text("Reintentar")
            }
        }
        val all = actions
        if (all == null) {
            if (error == null) Text("Cargando…")
            return@Column
        }
        val list = all.filter { pi.shows("action:${it.id}") }
        if (all.isEmpty()) {
            Text("No hay acciones. Añádelas en /opt/saulet-pi/config.json de la Pi.")
        } else if (list.isEmpty()) {
            Text("Has ocultado todos los botones. Puedes volver a mostrarlos con el lápiz de arriba.")
        }
        list.groupBy { it.group.ifBlank { "Acciones" } }.forEach { (group, items) ->
            Text(group, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp))
            items.forEach { a ->
                OutlinedButton(
                    onClick = { if (a.confirm) confirming = a else run(a) },
                    enabled = running == null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(a.label, Modifier.weight(1f))
                        if (running == a.id) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.PlayArrow, null)
                        }
                    }
                }
            }
        }
    }

    confirming?.let { a ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text(a.label) },
            text = { Text("¿Seguro que quieres hacerlo?") },
            confirmButton = { TextButton(onClick = { confirming = null; run(a) }) { Text("Sí, hacerlo") } },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text("Cancelar") } },
        )
    }

    result?.let { (a, r) ->
        AlertDialog(
            onDismissRequest = { result = null },
            title = { Text((if (r.ok) "✓ " else "✗ ") + a.label) },
            text = {
                Box(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        r.output.ifBlank { if (r.ok) "Hecho." else "Ha fallado (código ${r.code ?: "?"})." },
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { result = null }) { Text("Cerrar") } },
        )
    }
}

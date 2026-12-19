package com.saulet.picontroller

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.saulet.picontroller.data.PiDevice
import com.saulet.picontroller.data.PiStore
import com.saulet.picontroller.ui.CustomizeScreen
import com.saulet.picontroller.ui.DetailScreen
import com.saulet.picontroller.ui.PiListScreen
import com.saulet.picontroller.ui.SearchScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = PiStore(applicationContext)
        setContent {
            SauletTheme {
                App(store)
            }
        }
    }
}

@Composable
private fun App(store: PiStore) {
    var pis by remember { mutableStateOf(store.load()) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var customizeId by rememberSaveable { mutableStateOf<String?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }

    fun save(pi: PiDevice) {
        val list = if (pis.any { it.id == pi.id }) pis.map { if (it.id == pi.id) pi else it } else pis + pi
        pis = list
        store.save(list)
    }

    val customizing = pis.firstOrNull { it.id == customizeId }
    val open = pis.firstOrNull { it.id == openId }
    when {
        searching -> {
            BackHandler { searching = false }
            SearchScreen(
                existing = pis,
                onAdd = { pi -> save(pi); searching = false },
                onBack = { searching = false },
            )
        }
        customizing != null -> {
            BackHandler { customizeId = null }
            CustomizeScreen(pi = customizing, onChange = ::save, onBack = { customizeId = null })
        }
        open != null -> {
            BackHandler { openId = null }
            DetailScreen(pi = open, onBack = { openId = null }, onCustomize = { customizeId = open.id })
        }
        else -> PiListScreen(
            pis = pis,
            onOpen = { openId = it.id },
            onSave = ::save,
            onCustomize = { customizeId = it.id },
            onSearch = { searching = true },
            onDelete = { pi ->
                pis = pis.filterNot { it.id == pi.id }
                store.save(pis)
            },
        )
    }
}

/** Colores de la marca Saulet: frambuesa sobre fondo claro u oscuro. */
val SauletRaspberry = Color(0xFFB5174B)

@Composable
fun SauletTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme()) {
        darkColorScheme(
            primary = Color(0xFFFF8DAA),
            onPrimary = Color(0xFF5A0022),
            primaryContainer = Color(0xFF8C0E38),
            onPrimaryContainer = Color(0xFFFFD9E0),
            secondary = Color(0xFF8BD88B),
        )
    } else {
        lightColorScheme(
            primary = SauletRaspberry,
            onPrimary = Color.White,
            primaryContainer = Color(0xFFFFD9E0),
            onPrimaryContainer = Color(0xFF3F0016),
            secondary = Color(0xFF2E7D32),
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

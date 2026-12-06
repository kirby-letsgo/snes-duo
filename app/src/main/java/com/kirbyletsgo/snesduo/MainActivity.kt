package com.kirbyletsgo.snesduo

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.kirbyletsgo.snesduo.player.PlayerActivity
import com.kirbyletsgo.snesduo.rom.RomStaging
import com.kirbyletsgo.snesduo.rom.StagedRom
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Temporary home screen until the library (plan 2): pick a ROM file and play it. */
class MainActivity : ComponentActivity() {
    private var status by mutableStateOf<String?>(null)
    private var loading by mutableStateOf(false)

    private val pickRom = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) open(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                HomeScreen(status = status, loading = loading, onOpen = { pickRom.launch(arrayOf("*/*")) })
            }
        }
    }

    private fun open(uri: Uri) {
        if (loading) return
        loading = true
        status = "Loading…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { stageFromUri(uri) } }
            loading = false
            result
                .onSuccess { staged ->
                    status = null
                    play(staged)
                }.onFailure { status = it.message ?: "Couldn't open that file" }
        }
    }

    private fun play(staged: StagedRom) {
        startActivity(PlayerActivity.intent(this, staged))
    }

    private fun stageFromUri(uri: Uri): StagedRom {
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?: "game.sfc"
        val input = contentResolver.openInputStream(uri) ?: error("Couldn't read that file")
        return input.use { RomStaging.stage(it, name, File(cacheDir, "staged"), File(filesDir, "saves")) }
    }
}

@Composable
private fun HomeScreen(status: String?, loading: Boolean, onOpen: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("SNES Duo", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(24.dp))
            Button(onClick = onOpen, enabled = !loading) { Text("Open ROM") }
            if (status != null) {
                Spacer(Modifier.height(16.dp))
                Text(status)
            }
        }
    }
}

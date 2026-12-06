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
import com.kirbyletsgo.snesduo.launch.LaunchTarget
import com.kirbyletsgo.snesduo.library.rom.RomFiles
import com.kirbyletsgo.snesduo.library.rom.RomStaging
import com.kirbyletsgo.snesduo.player.PlayerActivity
import com.kirbyletsgo.snesduo.saves.SaveFolders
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
                .onSuccess { target ->
                    status = null
                    play(target)
                }.onFailure { status = it.message ?: "Couldn't open that file" }
        }
    }

    private fun play(target: LaunchTarget) {
        startActivity(PlayerActivity.intent(this, target))
    }

    private fun stageFromUri(uri: Uri): LaunchTarget {
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?: "game.sfc"
        val input = contentResolver.openInputStream(uri) ?: error("Couldn't read that file")
        val staged = input.use { RomStaging.stage(it, name, File(cacheDir, "staged")) }
        val title = RomFiles.titleFromFileName(name)
        val saveDir = SaveFolders.forGame(File(filesDir, "saves"), title, staged.crc32)
        return LaunchTarget(staged.romFile, saveDir, staged.crc32, title)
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

package com.mercan.datashredder

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import java.security.SecureRandom
import java.util.Locale
import kotlin.math.max

private enum class PassMode(val label: String, val passes: Int) {
    ZERO("Zero Fill (1 pass)", 1), ONE("One Fill (1 pass)", 1),
    RANDOM("Random Data (1 pass)", 1), THREE("3-pass (Random / Zero / Random)", 3),
    SEVEN("7-pass (alternating)", 7)
}

class MainActivity : ComponentActivity() {
    private var selectedUri by mutableStateOf<Uri?>(null)
    private var selectedName by mutableStateOf("No file selected")
    private var running by mutableStateOf(false)
    private var progress by mutableFloatStateOf(0f)
    private var status by mutableStateOf("Choose a file to begin.")
    private var detail by mutableStateOf("")
    private var elapsed by mutableLongStateOf(0L)
    private var written by mutableLongStateOf(0L)
    private var speed by mutableStateOf("0 MB/s")
    private var job: Job? = null
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { selectedUri = uri; selectedName = uri.lastPathSegment?.substringAfterLast('/') ?: "Selected file"; status = "File selected. Back up data first." }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var mode by remember { mutableStateOf(PassMode.RANDOM) }
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF65D6AD), secondary = Color(0xFF80CBC4), background = Color(0xFF101416), surface = Color(0xFF1B2326))) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("MERCAN", color = MaterialTheme.colorScheme.primary)
                        Text("Data Shredder", style = MaterialTheme.typography.headlineLarge)
                        Text("Best-effort file overwrite utility", color = Color.LightGray)
                        Card { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("TARGET FILE", color = MaterialTheme.colorScheme.primary); Text(selectedName)
                            OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !running) { Text("Select file") }
                        } }
                        Card { Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text("OVERWRITE METHOD", color = MaterialTheme.colorScheme.primary)
                            PassMode.entries.forEach { item -> Row(Modifier.fillMaxWidth()) {
                                RadioButton(selected = mode == item, onClick = { if (!running) mode = item }, enabled = !running)
                                Text(item.label, modifier = Modifier.padding(top = 12.dp))
                            } }
                        } }
                        Card { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("PROGRESS", color = MaterialTheme.colorScheme.primary)
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            Text("${(progress * 100).toInt()}% • ${written / 1048576} MB written")
                            Text("Elapsed: ${elapsed}s    Speed: $speed")
                            Text(status)
                            if (detail.isNotBlank()) Text(detail, color = Color.LightGray)
                        } }
                        Button(onClick = {
                            val uri = selectedUri
                            if (uri == null) { status = "Select a file first."; return@Button }
                            running = true; progress = 0f; written = 0; elapsed = 0; detail = ""; status = "Starting…"
                            job = lifecycleScope.launch {
                                val start = System.currentTimeMillis()
                                val result = withContext(Dispatchers.IO) {
                                    try {
                                        val pfd = contentResolver.openFileDescriptor(uri, "rw") ?: error("Provider did not open the file for writing.")
                                        pfd.use { descriptor ->
                                            val size = descriptor.statSize
                                            require(size > 0) { "File size is unknown or empty; refusing to overwrite." }
                                            FileOutputStream(descriptor.fileDescriptor).use { out ->
                                                val random = SecureRandom(); val buffer = ByteArray(1024 * 1024); var total = 0L
                                                for (pass in 0 until mode.passes) {
                                                    var offset = 0L
                                                    while (offset < size) {
                                                        if (!isActive) throw kotlinx.coroutines.CancellationException("Cancelled")
                                                        val count = minOf(buffer.size.toLong(), size - offset).toInt()
                                                        val randomPass = mode == PassMode.RANDOM || (mode == PassMode.THREE && pass != 1) || (mode == PassMode.SEVEN && pass % 2 == 0)
                                                        if (randomPass) random.nextBytes(buffer) else java.util.Arrays.fill(buffer, if (mode == PassMode.ONE) 0xFF.toByte() else 0.toByte())
                                                        out.write(buffer, 0, count); offset += count; total += count
                                                        withContext(Dispatchers.Main) {
                                                            written = total; progress = (total.toDouble() / (size.toDouble() * mode.passes)).toFloat().coerceIn(0f, 1f)
                                                            elapsed = (System.currentTimeMillis() - start) / 1000
                                                            speed = String.format(Locale.US, "%.2f MB/s", total / 1048576.0 / max(1L, elapsed))
                                                        }
                                                    }
                                                    out.flush()
                                                }
                                            }
                                        }
                                        "Completed write pass(es)."
                                    } catch (e: Exception) { "Failed: ${e.message ?: e.javaClass.simpleName}" }
                                }
                                status = result
                                detail = if (result.startsWith("Completed")) "Provider accepted writes; physical NAND-cell erasure is not verifiable." else "No successful completion can be claimed."
                                if (result.startsWith("Completed")) progress = 1f
                                running = false
                            }
                        }, enabled = !running, modifier = Modifier.fillMaxWidth()) { Text("START OVERWRITE") }
                        OutlinedButton(onClick = { job?.cancel(); running = false; status = "Cancelled. Partial overwrite may have occurred." }, enabled = running, modifier = Modifier.fillMaxWidth()) { Text("CANCEL") }
                        Text("WARNING: Destructive operation. Back up first. Storage providers may reject writes. Flash wear-leveling and TRIM prevent guarantees of physical erasure.", color = Color(0xFFFFCC80), style = MaterialTheme.typography.bodySmall)
                        Text("Initial build does not include root mode, free-space wipe, pause/resume, persistent history or TXT reports.", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                    }
                }
            }
        }
    }
}

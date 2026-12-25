package com.example.ffmpeg4android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                FFmpegScreen(nativeLibDir = applicationInfo.nativeLibraryDir)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FFmpegScreen(nativeLibDir: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var argsText by remember { mutableStateOf("-version") }
    var outputText by remember { mutableStateOf("Native dir: $nativeLibDir") }
    var inputCachePath by remember { mutableStateOf<String?>(null) }
    var outputCachePath by remember { mutableStateOf<String?>(null) }
    var sourceDisplayName by remember { mutableStateOf<String?>(null) }
    var activeProcess by remember { mutableStateOf<Process?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var isRunning by remember { mutableStateOf(false) }

    val pickInputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                isRunning = true
                outputText = "Inputbestand kopiëren naar cache..."
                val cached = withContext(Dispatchers.IO) {
                    val outFile = File(context.cacheDir, "input_media")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(outFile).use { output -> input.copyTo(output) }
                    }
                    outFile.absolutePath
                }
                val dispName = context.contentResolver.query(
                    uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
                )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                sourceDisplayName = dispName
                inputCachePath = cached
                val outFile = File(context.cacheDir, "output_result.mp4")
                outputCachePath = outFile.absolutePath
                argsText = "-y -i \"$cached\" -c:v libx264 -crf 23 -preset fast -c:a copy \"${outFile.absolutePath}\""
                outputText = "Input klaar: $cached\nOutput target: ${outFile.absolutePath}"
                isRunning = false
            }
        }
    }

    val saveOutputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri: Uri? ->
        val outPath = outputCachePath
        if (uri != null && outPath != null) {
            scope.launch {
                val msg = withContext(Dispatchers.IO) {
                    val argOut = Regex("""(?:"([^"]+)"|(\S+))""").findAll(argsText)
                        .map { it.groupValues[1].ifEmpty { it.groupValues[2] } }
                        .lastOrNull { it.startsWith(context.cacheDir.absolutePath) && it != inputCachePath }
                    val candidate = File(argOut ?: outPath)
                    val fallback = File(context.cacheDir, "output_result2.mp4").takeIf { it.exists() }
                        ?: File(context.cacheDir, "output_result.mp4").takeIf { it.exists() }
                    val src = if (candidate.exists()) candidate else fallback
                    if (src == null || !src.exists()) return@withContext "Geen outputbestand gevonden om op te slaan."
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        src.inputStream().use { input -> input.copyTo(out) }
                    }
                    "Opgeslagen (${src.length()} bytes)."
                }
                outputText = "$outputText\n$msg"
            }
        }
    }

    fun splitShellArgs(raw: String): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var quoteChar: Char? = null
        for (ch in raw) {
            when {
                quoteChar != null -> {
                    if (ch == quoteChar) quoteChar = null else current.append(ch)
                }
                ch == '"' || ch == '\'' -> quoteChar = ch
                ch.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        tokens.add(current.toString())
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) tokens.add(current.toString())
        return tokens
    }

    fun resolveSoName(binaryName: String): String =
        if (binaryName == "ffprobe") "libffprobe.so" else "libffmpeg.so"

    fun runBinary(binaryName: String, args: String) {
        if (isRunning) return
        isRunning = true
        outputText = "Starten: $binaryName $args\n"
        val job = scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val soName = resolveSoName(binaryName)
                    val binFile = File(nativeLibDir, soName)
                    if (!binFile.exists()) {
                        return@withContext "Binary ontbreekt: ${binFile.absolutePath}"
                    }
                    val cmd = listOf(binFile.absolutePath) + splitShellArgs(args.trim())
                    val process = ProcessBuilder(cmd)
                        .redirectErrorStream(true)
                        .start()
                    activeProcess = process
                    val sb = StringBuilder()
                    BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            sb.appendLine(line)
                        }
                    }
                    val exitCode = process.waitFor()
                    sb.appendLine("\nExit code: $exitCode")
                    sb.toString()
                } catch (e: Exception) {
                    "Fout: ${e.message}"
                } finally {
                    activeProcess = null
                }
            }
            outputText = result
            isRunning = false
        }
        activeJob = job
    }

    fun stopBinary() {
        activeProcess?.destroyForcibly()
        activeJob?.cancel()
        activeProcess = null
        isRunning = false
        outputText = "$outputText\nProces afgebroken."
    }

    fun copyOutputToClipboard() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("FFmpeg.4.Android Log", outputText))
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("FFmpeg.4.Android") })
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = argsText == "-version",
                    onClick = { argsText = "-version" },
                    label = { Text("-version") }
                )
                FilterChip(
                    selected = argsText == "-encoders",
                    onClick = { argsText = "-encoders" },
                    label = { Text("-encoders") }
                )
                FilterChip(
                    selected = argsText.startsWith("-v quiet"),
                    onClick = {
                        val inp = inputCachePath ?: "/sdcard/test.mp4"
                        argsText = "-v quiet -print_format json -show_format -show_streams \"$inp\""
                    },
                    label = { Text("ffprobe JSON") }
                )
                FilterChip(
                    selected = argsText.contains("libx264"),
                    onClick = {
                        val inp = inputCachePath ?: "/sdcard/input.mp4"
                        val out = outputCachePath ?: "/sdcard/output.mp4"
                        argsText = "-y -i \"$inp\" -c:v libx264 -crf 23 -preset fast -c:a copy \"$out\""
                    },
                    label = { Text("x264 MP4") }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { pickInputLauncher.launch(arrayOf("video/*", "*/*")) },
                    enabled = !isRunning,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Kies input")
                }
                OutlinedButton(
                    onClick = {
                        val baseName = sourceDisplayName
                            ?.substringBeforeLast('.')
                            ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
                            ?.ifBlank { "output" }
                            ?: "output"
                        saveOutputLauncher.launch("${baseName}_ffmpeg.mp4")
                    },
                    enabled = !isRunning && outputCachePath != null,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Sla output op")
                }
            }

            OutlinedTextField(
                value = argsText,
                onValueChange = { argsText = it },
                label = { Text("Argumenten") },
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { runBinary("ffmpeg", argsText) },
                    enabled = !isRunning,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("ffmpeg")
                }
                Button(
                    onClick = { runBinary("ffprobe", argsText) },
                    enabled = !isRunning,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("ffprobe")
                }
                OutlinedButton(
                    onClick = { if (isRunning) stopBinary() else copyOutputToClipboard() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isRunning) "Stop" else "Kopieer log")
                }
            }

            Surface(
                tonalElevation = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Text(
                    text = outputText,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .padding(12.dp)
                        .verticalScroll(rememberScrollState())
                )
            }
        }
    }
}

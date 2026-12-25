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
    var vCodec by remember { mutableStateOf("libx264") }
    var crfVal by remember { mutableStateOf("23") }
    var presetVal by remember { mutableStateOf("fast") }
    var scaleVal by remember { mutableStateOf("orig") }
    var vFilter by remember { mutableStateOf("none") }
    var aMode by remember { mutableStateOf("copy") }
    var outExt by remember { mutableStateOf("mp4") }
    var manualOverride by remember { mutableStateOf(false) }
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
                inputCachePath = cached
                val outFile = File(context.cacheDir, "output_result.$outExt")
                outputCachePath = outFile.absolutePath
                manualOverride = false
                argsText = buildTranscodeCommand(cached, outFile.absolutePath)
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
                    val src = File(outPath)
                    if (!src.exists()) return@withContext "Geen outputbestand gevonden om op te slaan."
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

    fun buildTranscodeCommand(inp: String, outPath: String): String {
        val parts = mutableListOf("-y", "-i", "\"$inp\"")
        if (vCodec == "copy") {
            parts += listOf("-c:v", "copy")
        } else {
            parts += listOf("-c:v", vCodec)
            when (vCodec) {
                "libx264", "libx265" -> parts += listOf("-crf", crfVal, "-preset", presetVal)
                "libaom-av1" -> parts += listOf("-crf", crfVal, "-b:v", "0")
            }
        }

        val vfChain = mutableListOf<String>()
        when (scaleVal) {
            "1080p" -> vfChain += "scale=-2:1080"
            "720p" -> vfChain += "scale=-2:720"
            "480p" -> vfChain += "scale=-2:480"
        }
        when (vFilter) {
            "flipH" -> vfChain += "hflip"
            "flipV" -> vfChain += "vflip"
            "rot90" -> vfChain += "transpose=1"
            "sharp" -> vfChain += "unsharp=5:5:1.0:5:5:0.0"
            "eqBoost" -> vfChain += "eq=contrast=1.12:saturation=1.15"
        }
        if (vfChain.isNotEmpty() && vCodec != "copy") {
            parts += listOf("-vf", "\"${vfChain.joinToString(",")}\"")
        }

        when (aMode) {
            "copy" -> parts += listOf("-c:a", "copy")
            "libmp3lame" -> parts += listOf("-c:a", "libmp3lame", "-b:a", "192k")
            "loudnorm" -> parts += listOf("-af", "\"loudnorm\"", "-c:a", "libmp3lame", "-b:a", "192k")
            "none" -> parts += "-an"
        }

        parts += "\"$outPath\""
        return parts.joinToString(" ")
    }

    fun refreshAutoArgs() {
        if (manualOverride) return
        val inp = inputCachePath ?: "/sdcard/input.mp4"
        val baseOut = outputCachePath?.substringBeforeLast('.') ?: "/sdcard/output_result"
        val targetOut = "$baseOut.$outExt"
        argsText = buildTranscodeCommand(inp, targetOut)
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
                listOf("libx264", "libx265", "libaom-av1", "copy").forEach { codec ->
                    FilterChip(
                        selected = vCodec == codec && !manualOverride,
                        onClick = { vCodec = codec; manualOverride = false; refreshAutoArgs() },
                        label = { Text("V: $codec") }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("18", "23", "28").forEach { crf ->
                    FilterChip(
                        selected = crfVal == crf && !manualOverride,
                        onClick = { crfVal = crf; manualOverride = false; refreshAutoArgs() },
                        label = { Text("CRF $crf") }
                    )
                }
                listOf("ultrafast", "fast", "medium").forEach { pr ->
                    FilterChip(
                        selected = presetVal == pr && !manualOverride,
                        onClick = { presetVal = pr; manualOverride = false; refreshAutoArgs() },
                        label = { Text(pr) }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("orig", "1080p", "720p", "480p").forEach { sc ->
                    FilterChip(
                        selected = scaleVal == sc && !manualOverride,
                        onClick = { scaleVal = sc; manualOverride = false; refreshAutoArgs() },
                        label = { Text("Scale: $sc") }
                    )
                }
                listOf("none", "flipH", "flipV", "rot90", "sharp", "eqBoost").forEach { fl ->
                    FilterChip(
                        selected = vFilter == fl && !manualOverride,
                        onClick = { vFilter = fl; manualOverride = false; refreshAutoArgs() },
                        label = { Text("FX: $fl") }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("copy", "libmp3lame", "loudnorm", "none").forEach { am ->
                    FilterChip(
                        selected = aMode == am && !manualOverride,
                        onClick = { aMode = am; manualOverride = false; refreshAutoArgs() },
                        label = { Text("A: $am") }
                    )
                }
                listOf("mp4", "mkv", "webm").forEach { ext ->
                    FilterChip(
                        selected = outExt == ext && !manualOverride,
                        onClick = { outExt = ext; manualOverride = false; refreshAutoArgs() },
                        label = { Text(".$ext") }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = argsText == "-version",
                    onClick = { manualOverride = true; argsText = "-version" },
                    label = { Text("-version") }
                )
                FilterChip(
                    selected = argsText == "-encoders",
                    onClick = { manualOverride = true; argsText = "-encoders" },
                    label = { Text("-encoders") }
                )
                FilterChip(
                    selected = argsText == "-filters",
                    onClick = { manualOverride = true; argsText = "-filters" },
                    label = { Text("-filters") }
                )
                FilterChip(
                    selected = argsText.startsWith("-v quiet"),
                    onClick = {
                        manualOverride = true
                        val inp = inputCachePath ?: "/sdcard/test.mp4"
                        argsText = "-v quiet -print_format json -show_format -show_streams \"$inp\""
                    },
                    label = { Text("ffprobe JSON") }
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
                    onClick = { saveOutputLauncher.launch("output_ffmpeg.$outExt") },
                    enabled = !isRunning && outputCachePath != null,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Sla output op")
                }
            }

            OutlinedTextField(
                value = argsText,
                onValueChange = { manualOverride = true; argsText = it },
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

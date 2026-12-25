package com.example.ffmpeg4android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import kotlinx.coroutines.Dispatchers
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
    val scope = rememberCoroutineScope()
    var argsText by remember { mutableStateOf("-version") }
    var outputText by remember { mutableStateOf("Native dir: $nativeLibDir") }
    var isRunning by remember { mutableStateOf(false) }

    fun runBinary(binaryName: String, args: String) {
        if (isRunning) return
        isRunning = true
        outputText = "Bezig met uitvoeren van $binaryName $args..."
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val binFile = File(nativeLibDir, binaryName)
                    if (!binFile.exists()) {
                        return@withContext "Binary niet gevonden: ${binFile.absolutePath}"
                    }
                    val cmd = listOf(binFile.absolutePath) +
                        args.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                    val process = ProcessBuilder(cmd)
                        .redirectErrorStream(true)
                        .start()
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
                }
            }
            outputText = result
            isRunning = false
        }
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(
                value = argsText,
                onValueChange = { argsText = it },
                label = { Text("Argumenten") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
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
                    Text("Run ffmpeg")
                }
                Button(
                    onClick = { runBinary("ffprobe", argsText) },
                    enabled = !isRunning,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Run ffprobe")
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

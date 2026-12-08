package com.omnicode.ai.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omnicode.ai.runtime.LinuxRuntimeManager
import kotlinx.coroutines.launch

@Composable
fun RuntimeManagerScreen(runtime: LinuxRuntimeManager) {
    val logs by runtime.terminalLogs.collectAsState()
    val isOmniRouteRunning by runtime.isOmniRouteRunning.collectAsState()
    val isOpenCodeRunning by runtime.isOpenCodeRunning.collectAsState()
    var commandInput by remember { mutableStateOf("") }
    var isRunningCmd by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // Auto-scroll to bottom whenever new terminal logs arrive
    LaunchedEffect(logs) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    fun runCommand() {
        val cmd = commandInput.trim()
        if (cmd.isEmpty() || isRunningCmd) return
        commandInput = ""
        scope.launch {
            isRunningCmd = true
            try {
                runtime.executeInUbuntu(cmd)
            } finally {
                isRunningCmd = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Android 16 PRoot Ubuntu Terminal", style = MaterialTheme.typography.titleLarge)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    scope.launch {
                        if (isOmniRouteRunning) runtime.stopOmniRoute()
                        else runtime.startOmniRoute()
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text(if (isOmniRouteRunning) "Stop OmniRoute" else "Start OmniRoute")
            }

            Button(
                onClick = {
                    scope.launch {
                        if (isOpenCodeRunning) runtime.stopOpenCodeServer()
                        else runtime.startOpenCodeServer()
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text(if (isOpenCodeRunning) "Stop OpenCode" else "Start OpenCode")
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { runtime.clearTerminalLogs() },
                modifier = Modifier.weight(1f)
            ) {
                Text("Clear Screen")
            }
            OutlinedButton(
                onClick = {
                    if (runtime.copyTerminalLogsToClipboard()) {
                        Toast.makeText(context, "Terminal logs copied!", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Copy Logs")
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF0A0A0A), RoundedCornerShape(10.dp))
                .padding(10.dp)
                .verticalScroll(scrollState)
        ) {
            Text(
                text = logs,
                color = Color(0xFF4ADE80),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = commandInput,
                onValueChange = { commandInput = it },
                placeholder = { Text("Command (e.g. npm i -g omniroute@3.8.50)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { runCommand() }),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { runCommand() },
                enabled = !isRunningCmd,
                modifier = Modifier.alignByBaseline()
            ) {
                Text(if (isRunningCmd) "..." else "Exec")
            }
        }
    }
}

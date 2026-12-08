package com.omnicode.ai.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.omnicode.ai.runtime.LinuxRuntimeManager
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AiProvidersScreen(runtime: LinuxRuntimeManager) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("omnicode_keys", Context.MODE_PRIVATE) }
    val omniRunning by runtime.isOmniRouteRunning.collectAsState()
    val scope = rememberCoroutineScope()

    var showWebDashboard by remember { mutableStateOf(false) }
    var useLocalOmniRoute by remember { mutableStateOf(prefs.getBoolean("use_omniroute", true)) }
    var customEndpoint by remember { mutableStateOf(prefs.getString("custom_endpoint", "https://openrouter.ai/api/v1") ?: "") }
    var apiKey by remember { mutableStateOf(prefs.getString("api_key", "") ?: "") }
    var model by remember { mutableStateOf(prefs.getString("model", "auto/best-coding") ?: "auto/best-coding") }
    var statusMsg by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("OmniRoute & OpenCode", style = MaterialTheme.typography.titleLarge)
            Button(onClick = { showWebDashboard = !showWebDashboard }) {
                Text(if (showWebDashboard) "Model Config" else "OmniRoute UI")
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (showWebDashboard) {
            if (!omniRunning) {
                Button(onClick = { scope.launch { runtime.startOmniRoute() } }) {
                    Text("Start OmniRoute Server (:20128)")
                }
            }
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = WebViewClient()
                        loadUrl("http://127.0.0.1:20128")
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Switch(checked = useLocalOmniRoute, onCheckedChange = { useLocalOmniRoute = it })
                    Text("Route OpenCode via Local OmniRoute (:20128)")
                }

                if (!useLocalOmniRoute) {
                    OutlinedTextField(
                        value = customEndpoint,
                        onValueChange = { customEndpoint = it },
                        label = { Text("OpenAI-Compatible Base URL (e.g. https://openrouter.ai/api/v1)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key (Leave blank for OmniRoute Free Models)") },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model ID (e.g. auto/best-coding, auto/best-free)") },
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = {
                        prefs.edit()
                            .putBoolean("use_omniroute", useLocalOmniRoute)
                            .putString("custom_endpoint", customEndpoint)
                            .putString("api_key", apiKey)
                            .putString("model", model)
                            .apply()
                        runtime.syncOpenCodeConfig()
                        statusMsg = "Saved & Synced to ~/.config/opencode/opencode.json!"
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Save & Sync OpenCode Config") }

                if (statusMsg.isNotEmpty()) {
                    Text(statusMsg, color = MaterialTheme.colorScheme.secondary)
                }
            }
        }
    }
}

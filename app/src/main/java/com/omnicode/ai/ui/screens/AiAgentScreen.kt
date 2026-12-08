package com.omnicode.ai.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.omnicode.ai.runtime.AiCodingAgentEngine
import kotlinx.coroutines.launch

data class AgentMsg(val role: String, val content: String)

@Composable
fun AiAgentScreen(agentEngine: AiCodingAgentEngine) {
    var input by remember { mutableStateOf("") }
    var isWorking by remember { mutableStateOf(false) }
    val messages = remember {
        mutableStateListOf(
            AgentMsg("OpenCode Agent", "আমি আপনার /workspace প্রজেক্টে সরাসরি OpenCode CLI এবং OmniRoute মডেল ব্যবহার করে কাজ করার জন্য প্রস্তুত। কী প্রজেক্ট তৈরি বা এডিট করতে হবে লিখুন।")
        )
    }
    val scope = rememberCoroutineScope()

    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        Text("OpenCode AI Coding Agent", style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages) { msg ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (msg.role == "You") MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                        else MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(msg.role, style = MaterialTheme.typography.labelMedium)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(msg.content)
                    }
                }
            }
        }

        if (isWorking) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Ask OpenCode to build, debug, or edit...") }
            )
            Spacer(modifier = Modifier.width(8.dp))
            IconButton(
                enabled = !isWorking,
                onClick = {
                    if (input.isNotBlank()) {
                        val prompt = input
                        input = ""
                        messages.add(AgentMsg("You", prompt))
                        isWorking = true
                        scope.launch {
                            try {
                                val finalAns = agentEngine.runAgentTask(prompt) { stepLog ->
                                    messages.add(AgentMsg("Status", stepLog))
                                }
                                messages.add(AgentMsg("OpenCode Output", finalAns))
                            } catch (e: Exception) {
                                messages.add(AgentMsg("Error", "${e.message}"))
                            } finally {
                                isWorking = false
                            }
                        }
                    }
                }
            ) {
                Icon(Icons.Default.Send, contentDescription = "Run OpenCode")
            }
        }
    }
}

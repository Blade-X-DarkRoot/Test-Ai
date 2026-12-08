package com.omnicode.ai.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.omnicode.ai.runtime.LinuxRuntimeManager
import java.io.File

@Composable
fun WorkspaceScreen(runtime: LinuxRuntimeManager) {
    val rootDir = remember { runtime.workspaceDir.canonicalFile }
    var currentDir by remember { mutableStateOf(rootDir) }
    var selectedFile by remember { mutableStateOf<File?>(null) }
    var fileContent by remember { mutableStateOf("") }
    var files by remember { mutableStateOf(currentDir.listFiles()?.toList() ?: emptyList()) }

    fun refresh() {
        files = currentDir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name })) ?: emptyList()
    }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (currentDir.canonicalPath != rootDir.canonicalPath) {
                    IconButton(onClick = {
                        val parent = currentDir.parentFile?.canonicalFile
                        if (parent != null && parent.path.startsWith(rootDir.path)) {
                            currentDir = parent
                            refresh()
                        }
                    }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                }
                Text(currentDir.name, style = MaterialTheme.typography.titleLarge)
            }
            Row {
                IconButton(onClick = { refresh() }) { Icon(Icons.Default.Refresh, contentDescription = "Refresh") }
                Button(onClick = {
                    val f = File(currentDir, "script_${System.currentTimeMillis() % 1000}.py")
                    f.writeText("# OmniCode AI Workspace File\nprint('Hello from Ubuntu!')\n")
                    refresh()
                }) { Text("+ File") }
            }
        }

        if (selectedFile != null) {
            Text("Editing: ${selectedFile!!.name}", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = fileContent,
                onValueChange = { fileContent = it },
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    selectedFile?.writeText(fileContent)
                    selectedFile = null
                    refresh()
                }) { Text("Save") }
                OutlinedButton(onClick = { selectedFile = null }) { Text("Close") }
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(files) { file ->
                    ListItem(
                        headlineContent = { Text(file.name) },
                        leadingContent = {
                            Icon(if (file.isDirectory) Icons.Default.Folder else Icons.Default.Code, null)
                        },
                        trailingContent = {
                            IconButton(onClick = {
                                if (file.canonicalPath.startsWith(rootDir.path + File.separator)) {
                                    file.deleteRecursively()
                                    refresh()
                                }
                            }) { Icon(Icons.Default.Delete, contentDescription = "Delete") }
                        },
                        modifier = Modifier.clickable {
                            val canon = file.canonicalFile
                            if (canon.path.startsWith(rootDir.path)) {
                                if (canon.isDirectory) {
                                    currentDir = canon
                                    refresh()
                                } else {
                                    selectedFile = canon
                                    fileContent = canon.readText()
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

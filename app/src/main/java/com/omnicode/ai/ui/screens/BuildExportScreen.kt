package com.omnicode.ai.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.omnicode.ai.runtime.LinuxRuntimeManager
import kotlinx.coroutines.launch

@Composable
fun BuildExportScreen(runtime: LinuxRuntimeManager) {
    var githubUsername by remember { mutableStateOf("") }
    var repoName by remember { mutableStateOf("") }
    var githubPat by remember { mutableStateOf("") }
    var outputLog by remember { mutableStateOf("Ready to archive or safely push project to GitHub.") }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Build, ZIP & Safe GitHub Push", style = MaterialTheme.typography.titleLarge)

        OutlinedTextField(
            value = githubUsername,
            onValueChange = { githubUsername = it },
            label = { Text("GitHub Username") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = repoName,
            onValueChange = { repoName = it },
            label = { Text("Repository Name") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = githubPat,
            onValueChange = { githubPat = it },
            label = { Text("GitHub Personal Access Token (PAT)") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )

        Button(
            onClick = {
                scope.launch {
                    outputLog = "Creating workspace archive..."
                    val res = runtime.executeInUbuntu("tar -czf /workspace/omnicode_export.tar.gz --exclude='omnicode_export.tar.gz' . && ls -lh /workspace/omnicode_export.tar.gz")
                    outputLog = if (res.isSuccess) "Archive Created:\n${res.output}" else "Error:\n${res.output}"
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Export Workspace Archive (.tar.gz)") }

        Button(
            onClick = {
                if (githubUsername.isNotBlank() && repoName.isNotBlank() && githubPat.isNotBlank()) {
                    scope.launch {
                        outputLog = "Pushing securely to GitHub (via GIT_ASKPASS, no --force)..."
                        val cleanRemoteUrl = "https://github.com/$githubUsername/$repoName.git"
                        val dollar = "$"
                        val askPassScript = """
                            printf '#!/bin/sh\ncase "${dollar}1" in\n*Username*) echo "${dollar}GIT_USER" ;;\n*Password*) echo "${dollar}GIT_TOKEN" ;;\nesac\n' > /tmp/git-askpass.sh
                            chmod 700 /tmp/git-askpass.sh
                            git config --global user.email "agent@omnicode.ai"
                            git config --global user.name "OmniCode AI Agent"
                            git init
                            git branch -M main
                            git add .
                            git commit -m "OmniCode AI automated commit" || true
                            git remote remove origin 2>/dev/null || true
                            git remote add origin "$cleanRemoteUrl"
                            GIT_ASKPASS=/tmp/git-askpass.sh git push -u origin main
                            EXIT_CODE=${dollar}?
                            rm -f /tmp/git-askpass.sh
                            exit ${dollar}EXIT_CODE
                        """.trimIndent()

                        val res = runtime.executeInUbuntu(
                            command = askPassScript,
                            extraEnv = mapOf("GIT_USER" to githubUsername, "GIT_TOKEN" to githubPat)
                        )
                        outputLog = if (res.isSuccess) {
                            "✅ Safely Pushed to GitHub!\n${res.output}"
                        } else {
                            "⚠️ Push Failed (Exit ${res.exitCode}): Pull remote changes first or check repo permissions.\n${res.output}"
                        }
                    }
                } else {
                    outputLog = "Please enter GitHub Username, Repo Name, and PAT."
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Safe Push to GitHub & Trigger Actions") }

        Card(modifier = Modifier.fillMaxWidth()) {
            Text(outputLog, modifier = Modifier.padding(12.dp))
        }
    }
}

package com.omnicode.ai.runtime

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class AiCodingAgentEngine(
    private val context: Context,
    private val runtime: LinuxRuntimeManager
) {
    /**
     * Sandboxed File Helper: কেবল /workspace এর ভেতরের ফাইলেই অ্যাক্সেস অনুমোদিত
     */
    fun resolveSafeWorkspaceFile(relativePath: String): File {
        val workspaceRoot = runtime.workspaceDir.canonicalFile
        val targetFile = File(workspaceRoot, relativePath.removePrefix("/")).canonicalFile
        if (!targetFile.path.startsWith(workspaceRoot.path + File.separator) && targetFile != workspaceRoot) {
            throw SecurityException("Access Denied: Path traversal outside /workspace is blocked ($relativePath)")
        }
        return targetFile
    }

    suspend fun runAgentTask(
        userPrompt: String,
        onStepUpdate: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        if (!runtime.isUbuntuReady.value) {
            return@withContext "Runtime Error: অনুগ্রহ করে প্রথমে Home বা Runtime স্ক্রিন থেকে Ubuntu + OmniRoute + OpenCode ইনস্টল করুন।"
        }

        // ১. OmniRoute সার্ভার চালু না থাকলে অটো-স্টার্ট করা
        val prefs = context.getSharedPreferences("omnicode_keys", Context.MODE_PRIVATE)
        if (prefs.getBoolean("use_omniroute", true) && !runtime.isOmniRouteRunning.value) {
            onStepUpdate("Starting local OmniRoute Gateway (:20128)...")
            runtime.startOmniRoute()
        }

        // ২. OpenCode কনফিগারেশন সর্বশেষ মডেল ও API Key অনুযায়ী সিঙ্ক করা
        onStepUpdate("Syncing OpenCode configuration with OmniRoute...")
        runtime.syncOpenCodeConfig()

        // ৩. সরাসরি আসল OpenCode CLI এজেন্ট রান করা
        onStepUpdate("Executing OpenCode AI Agent inside /workspace...")
        val safePrompt = userPrompt.replace("'", "'\"'\"'")
        val result = runtime.executeInUbuntu("npx opencode run '$safePrompt'")

        return@withContext if (result.isSuccess) {
            "✅ OpenCode Agent Task Completed!\n\n${result.output.takeLast(3000)}"
        } else {
            "⚠️ OpenCode Exit Code (${result.exitCode}):\n${result.output.takeLast(3000)}"
        }
    }
}

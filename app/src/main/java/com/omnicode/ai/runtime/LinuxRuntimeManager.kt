package com.omnicode.ai.runtime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.json.JSONObject
import java.io.*
import java.net.Socket
import java.util.concurrent.TimeUnit

data class CommandResult(
    val exitCode: Int,
    val output: String
) {
    val isSuccess: Boolean get() = exitCode == 0
}

class LinuxRuntimeManager(private val context: Context) {

    companion object {
        // Stable verified OmniRoute version (3.8.55 has startup regression on PRoot)
        const val STABLE_OMNIROUTE_VERSION = "3.8.50"
    }

    private val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val baseDir = File(context.filesDir, "omnicode_env")
    private val tmpDir = File(context.cacheDir, "proot_tmp")
    private val rootfsDir = File(baseDir, "ubuntu-rootfs")
    private val nativeShimDir = File(baseDir, "native_libs")
    val workspaceDir = File(context.filesDir, "workspace")

    private val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
    private val prootBinary = File(nativeLibDir, "libproot.so")
    private val prootLoader = File(nativeLibDir, "libproot-loader.so")
    private val prootLoader32 = File(nativeLibDir, "libproot-loader32.so")
    private val libTalloc = File(nativeLibDir, "libtalloc.so")
    private val libAndroidShmem = File(nativeLibDir, "libandroid-shmem.so")

    private var omniRouteProcess: Process? = null
    private var openCodeProcess: Process? = null

    @Volatile
    private var isInstalling = false

    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _terminalLogs = MutableStateFlow("OmniCode AI Runtime Engine (Android ${Build.VERSION.RELEASE} Ready).\n")
    val terminalLogs: StateFlow<String> = _terminalLogs

    private val _installProgress = MutableStateFlow("")
    val installProgress: StateFlow<String> = _installProgress

    private val _isUbuntuReady = MutableStateFlow(false)
    val isUbuntuReady: StateFlow<Boolean> = _isUbuntuReady

    private val _isOmniRouteRunning = MutableStateFlow(false)
    val isOmniRouteRunning: StateFlow<Boolean> = _isOmniRouteRunning

    private val _isOpenCodeRunning = MutableStateFlow(false)
    val isOpenCodeRunning: StateFlow<Boolean> = _isOpenCodeRunning

    init {
        try {
            listOf(baseDir, tmpDir, rootfsDir, nativeShimDir, workspaceDir).forEach { dir ->
                if (!dir.exists()) {
                    dir.mkdirs()
                }
            }
            prepareNativeLibraryLinks()
            val hasRootfs = File(rootfsDir, ".rootfs_ok_v4").exists() || File(rootfsDir, "bin/bash").exists()
            if (hasRootfs) {
                writeAptNetworkConfig()
            }
            val hasStack = File(rootfsDir, ".stack_verified_v4").exists()
            _isUbuntuReady.value = hasStack || hasRootfs
            appendLog("[Native PRoot] Path: ${prootBinary.absolutePath} (Exists: ${prootBinary.exists()}, Exec: ${prootBinary.canExecute()})")
            appendLog("[Native Loader] Path: ${prootLoader.absolutePath} (Exists: ${prootLoader.exists()}, Exec: ${prootLoader.canExecute()})")
            appendLog("[Native talloc.so] Path: ${libTalloc.absolutePath} (Exists: ${libTalloc.exists()})")
            appendLog("[Android SDK] API ${Build.VERSION.SDK_INT} (${Build.VERSION.RELEASE})")
        } catch (e: Exception) {
            appendLog("[Init Error] ${e.message}")
        }
    }

    private fun writeAptNetworkConfig() {
        try {
            val resolvConf = File(rootfsDir, "etc/resolv.conf")
            resolvConf.parentFile?.mkdirs()
            resolvConf.writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")

            val aptConf = File(rootfsDir, "etc/apt/apt.conf.d/99omnicode")
            aptConf.parentFile?.mkdirs()
            aptConf.writeText(
                """
                APT::Sandbox::User "root";
                Acquire::ForceIPv4 "true";
                Acquire::Retries "5";
                Acquire::http::Timeout "30";
                Acquire::https::Timeout "30";
                APT::Install-Recommends "false";
                APT::Install-Suggests "false";
                """.trimIndent() + "\n"
            )
        } catch (_: Exception) {
        }
    }

    private fun prepareNativeLibraryLinks() {
        try {
            if (!nativeShimDir.exists()) {
                nativeShimDir.mkdirs()
            }
            if (libTalloc.exists()) {
                val talloc2Link = File(nativeShimDir, "libtalloc.so.2")
                if (talloc2Link.exists() || talloc2Link.isDirectory) {
                    talloc2Link.delete()
                }
                val proc = Runtime.getRuntime().exec(arrayOf("ln", "-sf", libTalloc.absolutePath, talloc2Link.absolutePath))
                if (proc.waitFor() != 0 || !talloc2Link.exists()) {
                    libTalloc.copyTo(talloc2Link, overwrite = true)
                }
                talloc2Link.setReadable(true, false)
                talloc2Link.setExecutable(true, false)
            }
            if (libAndroidShmem.exists()) {
                val shmemLink = File(nativeShimDir, "libandroid-shmem.so")
                if (!shmemLink.exists()) {
                    libAndroidShmem.copyTo(shmemLink, overwrite = true)
                    shmemLink.setReadable(true, false)
                    shmemLink.setExecutable(true, false)
                }
            }
        } catch (e: Exception) {
            appendLog("[Native Link Error] ${e.message}")
        }
    }

    fun launchInstallInBackground(onFinished: ((Boolean) -> Unit)? = null) {
        if (isInstalling) {
            appendLog("[Info] Installation already in progress...")
            return
        }
        runtimeScope.launch {
            val ok = installFullLinuxStack()
            onFinished?.invoke(ok)
        }
    }

    suspend fun installFullLinuxStack(): Boolean = withContext(Dispatchers.IO + NonCancellable) {
        if (isInstalling) return@withContext false
        isInstalling = true
        try {
            if (!prootBinary.exists()) {
                updateStatus("FATAL: libproot.so missing in nativeLibraryDir! Ensure arm64-v8a ABI is packaged.")
                return@withContext false
            }
            if (!prootLoader.exists()) {
                updateStatus("FATAL: libproot-loader.so missing in nativeLibraryDir! Rebuild APK with updated workflow.")
                return@withContext false
            }
            if (!libTalloc.exists()) {
                updateStatus("FATAL: libtalloc.so missing in nativeLibraryDir! Rebuild APK with updated workflow.")
                return@withContext false
            }
            prepareNativeLibraryLinks()

            val rootfsMarker = File(rootfsDir, ".rootfs_ok_v4")
            if (!rootfsMarker.exists()) {
                if (rootfsDir.exists()) {
                    rootfsDir.deleteRecursively()
                }
                rootfsDir.mkdirs()
                tmpDir.mkdirs()
                workspaceDir.mkdirs()

                updateStatus("Downloading Ubuntu 24.04 ARM64 RootFS...")
                val rootfsTar = File(tmpDir, "ubuntu-base.tar.gz")
                val ubuntuUrl = "https://cdimage.ubuntu.com/ubuntu-base/noble/daily/current/noble-base-arm64.tar.gz"
                downloadFile(ubuntuUrl, rootfsTar)

                updateStatus("Extracting Ubuntu RootFS...")
                extractTarGz(rootfsTar, rootfsDir)
                if (rootfsTar.exists()) {
                    rootfsTar.delete()
                }

                ensureRootfsPermissionsAndShells()
                writeAptNetworkConfig()

                rootfsMarker.writeText("ok")
                _isUbuntuReady.value = true
                appendLog("[Ubuntu] RootFS extracted & configured (IPv4 forced).")
            } else {
                writeAptNetworkConfig()
            }

            updateStatus("Verifying PRoot + Loader inside Ubuntu RootFS...")
            val probe = executeInUbuntu("uname -a && echo PROOT_ALIVE", forceRootfs = true)
            if (!probe.isSuccess || !probe.output.contains("PROOT_ALIVE")) {
                updateStatus("PRoot verification failed (Exit ${probe.exitCode}). Check Runtime Logs!")
                return@withContext false
            }

            updateStatus("Installing Node.js 22, Git, OmniRoute ($STABLE_OMNIROUTE_VERSION) & OpenCode...")
            val setupScript = """
                set -e
                export DEBIAN_FRONTEND=noninteractive
                apt-get -o Acquire::ForceIPv4=true update -y
                apt-get -o Acquire::ForceIPv4=true install -y --no-install-recommends curl git ca-certificates python3
                if ! command -v node >/dev/null 2>&1 || ! node -v | grep -q "^v22"; then
                    curl -4 -fsSL https://deb.nodesource.com/setup_22.x | bash -
                    apt-get -o Acquire::ForceIPv4=true install -y --no-install-recommends nodejs
                fi
                npm config set fund false
                npm config set audit false
                npm install -g omniroute@$STABLE_OMNIROUTE_VERSION opencode-ai
                node -v
                npm -v
                omniroute --version || true
                opencode --version || true
                echo "VERIFIED_OK"
            """.trimIndent()

            val result = executeInUbuntu(setupScript, forceRootfs = true)
            if (!result.isSuccess || !result.output.contains("VERIFIED_OK")) {
                updateStatus("Installation FAILED (Exit Code: ${result.exitCode}). Check Runtime Logs!")
                return@withContext false
            }

            syncOpenCodeConfig()
            File(rootfsDir, ".stack_verified_v4").writeText("verified")
            _isUbuntuReady.value = true
            updateStatus("SUCCESS: Ubuntu + Node.js + OmniRoute $STABLE_OMNIROUTE_VERSION + OpenCode Verified!")
            return@withContext true
        } catch (e: Exception) {
            updateStatus("Setup Exception: ${e.message ?: "Unknown error"}")
            appendLog("[Exception] ${e.stackTraceToString()}")
            return@withContext false
        } finally {
            isInstalling = false
        }
    }

    private fun ensureRootfsPermissionsAndShells() {
        val executableDirs = listOf("bin", "sbin", "usr/bin", "usr/sbin", "usr/local/bin", "lib", "usr/lib")
        executableDirs.forEach { rel ->
            val dir = File(rootfsDir, rel)
            if (dir.exists()) {
                dir.walkTopDown().forEach { f ->
                    try {
                        if (f.isFile) {
                            f.setReadable(true, false)
                            if (rel.contains("bin") || f.name.endsWith(".so") || f.name.contains(".so.")) {
                                f.setExecutable(true, false)
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }

        val candidates = listOf(
            File(rootfsDir, "usr/bin/bash"),
            File(rootfsDir, "bin/bash"),
            File(rootfsDir, "usr/bin/dash"),
            File(rootfsDir, "bin/dash"),
            File(rootfsDir, "usr/bin/sh"),
            File(rootfsDir, "bin/sh")
        )
        val workingShell = candidates.firstOrNull { it.exists() && it.isFile && it.length() > 0L }

        if (workingShell != null) {
            listOf(
                File(rootfsDir, "bin/sh"),
                File(rootfsDir, "usr/bin/sh"),
                File(rootfsDir, "bin/bash"),
                File(rootfsDir, "usr/bin/bash")
            ).forEach { targetShell ->
                try {
                    if (!targetShell.exists() || targetShell.length() == 0L) {
                        targetShell.parentFile?.mkdirs()
                        workingShell.copyTo(targetShell, overwrite = true)
                    }
                    targetShell.setReadable(true, false)
                    targetShell.setExecutable(true, false)
                } catch (_: Exception) {
                }
            }
        }
    }

    fun syncOpenCodeConfig() {
        try {
            val prefs = context.getSharedPreferences("omnicode_keys", Context.MODE_PRIVATE)
            val useLocalOmniRoute = prefs.getBoolean("use_omniroute", true)
            val baseUrl = if (useLocalOmniRoute) {
                "http://127.0.0.1:20128/v1"
            } else {
                prefs.getString("custom_endpoint", "https://openrouter.ai/api/v1")!!
                    .removeSuffix("/chat/completions")
            }
            val apiKey = prefs.getString("api_key", "omniroute-local-key").orEmpty().ifBlank { "omniroute-local-key" }
            val model = prefs.getString("model", "auto/best-coding").orEmpty().ifBlank { "auto/best-coding" }

            val configJson = JSONObject().apply {
                put("\$schema", "https://opencode.ai/config.json")
                put("model", "omniroute/$model")
                put("provider", JSONObject().apply {
                    put("omniroute", JSONObject().apply {
                        put("npm", "@ai-sdk/openai-compatible")
                        put("name", "OmniRoute Gateway")
                        put("options", JSONObject().apply {
                            put("baseURL", baseUrl)
                            put("apiKey", apiKey)
                        })
                        put("models", JSONObject().apply {
                            put(model, JSONObject().put("name", model))
                        })
                    })
                })
            }

            val openCodeConfigDir = File(rootfsDir, "root/.config/opencode")
            openCodeConfigDir.mkdirs()
            File(openCodeConfigDir, "opencode.json").writeText(configJson.toString(2))
            appendLog("[OpenCode Config] Synced -> Provider: $baseUrl | Model: $model")
        } catch (e: Exception) {
            appendLog("[OpenCode Config Error] ${e.message}")
        }
    }

    suspend fun startOmniRoute() = withContext(Dispatchers.IO) {
        if (_isOmniRouteRunning.value && isPortOpen("127.0.0.1", 20128)) return@withContext
        appendLog("[OmniRoute] Starting AI Gateway ($STABLE_OMNIROUTE_VERSION) on http://127.0.0.1:20128 ...")
        runtimeScope.launch {
            try {
                val startCmd = """
                    CURRENT_VER=$(omniroute --version 2>/dev/null || echo "none")
                    if ! command -v omniroute >/dev/null 2>&1 || echo "${'$'}CURRENT_VER" | grep -q "3.8.55"; then
                        echo "[OmniRoute] Installing verified omniroute@$STABLE_OMNIROUTE_VERSION..."
                        npm install -g omniroute@$STABLE_OMNIROUTE_VERSION
                    fi
                    omniroute --port 20128
                """.trimIndent()
                val cmd = buildProotCommand(startCmd)
                val pb = ProcessBuilder(cmd)
                setupProotEnv(pb)
                pb.redirectErrorStream(true)
                omniRouteProcess = pb.start()
                streamOutput(omniRouteProcess!!, "[OmniRoute]")
            } catch (e: Exception) {
                appendLog("[OmniRoute Error] ${e.message}")
                _isOmniRouteRunning.value = false
            }
        }
        repeat(60) {
            delay(1000)
            if (isPortOpen("127.0.0.1", 20128)) {
                _isOmniRouteRunning.value = true
                appendLog("[OmniRoute] LIVE at http://127.0.0.1:20128")
                return@withContext
            }
        }
        appendLog("[OmniRoute] Warning: Port 20128 did not respond within 60s. Check logs above.")
    }

    fun stopOmniRoute() {
        try {
            omniRouteProcess?.destroyForcibly()
        } catch (_: Exception) {
        }
        omniRouteProcess = null
        _isOmniRouteRunning.value = false
        appendLog("[OmniRoute] Stopped.")
    }

    suspend fun startOpenCodeServer() = withContext(Dispatchers.IO) {
        if (_isOpenCodeRunning.value && isPortOpen("127.0.0.1", 4096)) return@withContext
        syncOpenCodeConfig()
        appendLog("[OpenCode] Starting OpenCode Server on :4096...")
        runtimeScope.launch {
            try {
                val startCmd = """
                    if ! command -v opencode >/dev/null 2>&1; then
                        npm install -g opencode-ai
                    fi
                    opencode serve --port 4096
                """.trimIndent()
                val cmd = buildProotCommand(startCmd)
                val pb = ProcessBuilder(cmd)
                setupProotEnv(pb)
                pb.redirectErrorStream(true)
                openCodeProcess = pb.start()
                _isOpenCodeRunning.value = true
                streamOutput(openCodeProcess!!, "[OpenCode]")
            } catch (e: Exception) {
                appendLog("[OpenCode Error] ${e.message}")
                _isOpenCodeRunning.value = false
            }
        }
    }

    fun stopOpenCodeServer() {
        try {
            openCodeProcess?.destroyForcibly()
        } catch (_: Exception) {
        }
        openCodeProcess = null
        _isOpenCodeRunning.value = false
        appendLog("[OpenCode] Stopped.")
    }

    fun clearTerminalLogs() {
        _terminalLogs.value = "root@omnicode:/workspace# [Terminal Cleared]\n"
    }

    suspend fun executeInUbuntu(
        command: String,
        forceRootfs: Boolean = false,
        extraEnv: Map<String, String> = emptyMap()
    ): CommandResult = withContext(Dispatchers.IO) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) {
            return@withContext CommandResult(0, "")
        }
        if (trimmed == "clear" || trimmed == "cls" || trimmed == "reset") {
            clearTerminalLogs()
            return@withContext CommandResult(0, "")
        }

        appendLog("\nroot@omnicode:/workspace# $trimmed")
        return@withContext try {
            val rootfsExists = File(rootfsDir, "bin/bash").exists() || File(rootfsDir, "bin/sh").exists()
            if (!prootBinary.exists()) {
                val msg = "PRoot binary missing in nativeLibraryDir."
                appendLog(msg)
                return@withContext CommandResult(-1, msg)
            }
            if (!forceRootfs && !rootfsExists) {
                val msg = "Ubuntu RootFS not extracted yet. Please tap 'Install & Verify Linux + AI Stack' on Home tab first."
                appendLog(msg)
                return@withContext CommandResult(-1, msg)
            }
            if (!tmpDir.exists()) tmpDir.mkdirs()
            if (!workspaceDir.exists()) workspaceDir.mkdirs()

            writeAptNetworkConfig()

            val wrappedCommand = "mkdir -p /root /workspace /tmp && cd /workspace && $trimmed"
            val cmd = buildProotCommand(wrappedCommand)
            val pb = ProcessBuilder(cmd)
            setupProotEnv(pb, extraEnv)
            pb.redirectErrorStream(true)

            val process = pb.start()
            try {
                process.outputStream.close()
            } catch (_: Exception) {
            }

            val output = StringBuilder()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val cleanLine = (line ?: "").replace(Regex("\u001B\\[[;\\d]*[ -/]*[@-~]"), "")
                    output.append(cleanLine).append("\n")
                    appendLog(cleanLine)
                }
            }
            val code = process.waitFor()
            if (code == 0 && output.isEmpty()) {
                appendLog("[OK]")
            } else if (code != 0) {
                appendLog("[Exit Code: $code]")
            }
            CommandResult(code, output.toString())
        } catch (e: Exception) {
            val err = "Exec Exception: ${e.message}"
            appendLog(err)
            CommandResult(-1, err)
        }
    }

    private fun buildProotCommand(shellCommand: String): List<String> {
        val shellPath = when {
            File(rootfsDir, "bin/bash").exists() -> "/bin/bash"
            File(rootfsDir, "usr/bin/bash").exists() -> "/usr/bin/bash"
            else -> "/bin/sh"
        }
        return listOf(
            prootBinary.absolutePath,
            "--kill-on-exit",
            "--link2symlink",
            "-r", rootfsDir.absolutePath,
            "-0",
            "-w", "/workspace",
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "${workspaceDir.absolutePath}:/workspace",
            shellPath, "-c", shellCommand
        )
    }

    private fun setupProotEnv(pb: ProcessBuilder, extraEnv: Map<String, String> = emptyMap()) {
        val env = pb.environment()
        env.remove("LD_PRELOAD")
        env["LD_LIBRARY_PATH"] = "${nativeShimDir.absolutePath}:${nativeLibDir.absolutePath}"
        env["PROOT_LOADER"] = prootLoader.absolutePath
        if (prootLoader32.exists()) {
            env["PROOT_LOADER_32"] = prootLoader32.absolutePath
        }
        env["PROOT_TMP_DIR"] = tmpDir.absolutePath
        env["PROOT_NO_SECCOMP"] = "1"
        env["HOME"] = "/root"
        env["TMPDIR"] = "/tmp"
        env["PATH"] = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
        env["TERM"] = "dumb"
        env["NO_COLOR"] = "1"
        env.putAll(extraEnv)
    }

    @Throws(IOException::class)
    private fun downloadFile(url: String, dest: File) {
        val request = Request.Builder().url(url).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} downloading $url")
            }
            val body = response.body ?: throw IOException("Empty response body from $url")
            dest.parentFile?.mkdirs()
            body.byteStream().use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output)
                }
            }
        }
    }

    @Throws(IOException::class)
    private fun extractTarGz(tarGzFile: File, destDir: File) {
        val canonicalDest = destDir.canonicalPath + File.separator
        val symlinks = mutableListOf<Pair<String, String>>()

        FileInputStream(tarGzFile).use { fis ->
            BufferedInputStream(fis).use { bis ->
                GzipCompressorInputStream(bis).use { gzis ->
                    TarArchiveInputStream(gzis).use { tais ->
                        var entry = tais.nextEntry
                        while (entry != null) {
                            val cleanName = entry.name.removePrefix("./")
                            if (cleanName.isNotEmpty()) {
                                val outFile = File(destDir, cleanName)
                                if (!outFile.canonicalPath.startsWith(canonicalDest) && outFile.canonicalPath != destDir.canonicalPath) {
                                    throw SecurityException("Blocked Zip-Slip entry: ${entry.name}")
                                }
                                if (entry.isDirectory) {
                                    outFile.mkdirs()
                                } else if (entry.isSymbolicLink) {
                                    symlinks.add(cleanName to entry.linkName)
                                } else {
                                    outFile.parentFile?.mkdirs()
                                    FileOutputStream(outFile).use { fos ->
                                        tais.copyTo(fos)
                                    }
                                    outFile.setReadable(true, false)
                                    if ((entry.mode and 0b001001001) != 0) {
                                        outFile.setExecutable(true, false)
                                    }
                                }
                            }
                            entry = tais.nextEntry
                        }
                    }
                }
            }
        }

        for ((linkRel, target) in symlinks) {
            val linkFile = File(destDir, linkRel)
            linkFile.parentFile?.mkdirs()
            if (linkFile.exists()) {
                linkFile.delete()
            }
            var created = false
            try {
                val p = Runtime.getRuntime().exec(arrayOf("ln", "-sf", target, linkFile.absolutePath))
                if (p.waitFor() == 0 && linkFile.exists()) {
                    created = true
                }
            } catch (_: Exception) {
            }

            if (!created) {
                val resolvedTarget = if (target.startsWith("/")) {
                    File(destDir, target.removePrefix("/"))
                } else {
                    File(linkFile.parentFile, target)
                }
                if (resolvedTarget.exists() && resolvedTarget.isFile) {
                    try {
                        resolvedTarget.copyTo(linkFile, overwrite = true)
                        linkFile.setReadable(true, false)
                        linkFile.setExecutable(resolvedTarget.canExecute(), false)
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun streamOutput(process: Process, prefix: String) {
        try {
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val cleanLine = (line ?: "").replace(Regex("\u001B\\[[;\\d]*[ -/]*[@-~]"), "")
                    appendLog("$prefix $cleanLine")
                }
            }
        } catch (e: Exception) {
            appendLog("$prefix [Stream Ended] ${e.message}")
        }
    }

    private fun isPortOpen(host: String, port: Int): Boolean {
        return try {
            Socket(host, port).use { true }
        } catch (_: Exception) {
            false
        }
    }

    private fun updateStatus(msg: String) {
        _installProgress.value = msg
        appendLog("[Status] $msg")
    }

    private fun appendLog(msg: String) {
        val updated = (_terminalLogs.value + "\n" + msg).takeLast(25000)
        _terminalLogs.value = updated
    }

    fun copyTerminalLogsToClipboard(): Boolean {
        return try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = ClipData.newPlainText("OmniCode Terminal Logs", _terminalLogs.value)
            clipboard?.setPrimaryClip(clip)
            true
        } catch (e: Exception) {
            appendLog("[Clipboard Error] ${e.message}")
            false
        }
    }
}

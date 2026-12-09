package com.aiplayground

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import android.graphics.Bitmap as AndroidBitmap

class ChatVM(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("aip", 0)
    val modelsDir = File(app.filesDir, "models").apply { mkdirs() }
    private val ctx: Context = app.applicationContext

    var screen by mutableStateOf(Screen.PICK)
    var current by mutableStateOf<Sel?>(null)
    val messages = mutableStateListOf<Msg>()
    var busy by mutableStateOf(false)
    var status by mutableStateOf("")
    var pendingImage by mutableStateOf<AndroidBitmap?>(null)
    var showError by mutableStateOf(false)
    var errorMessage by mutableStateOf("")

    val installed = mutableStateListOf<File>()
    val onlineBots = mutableStateListOf<OnlineCfg>()
    val dl = mutableStateMapOf<String, Float>()
    var dlError by mutableStateOf("")
    private val dlJobs = mutableMapOf<String, Job>()

    var hfRepos by mutableStateOf<List<HfRepo>>(emptyList())
    var hfRepo by mutableStateOf<String?>(null)
    var hfFiles by mutableStateOf<List<HfFile>>(emptyList())
    var hfMmproj by mutableStateOf<HfFile?>(null)
    var visionLoaded by mutableStateOf(false)
    var hfBusy by mutableStateOf(false)

    var systemPrompt by mutableStateOf(prefs.getString("sys", "You are a helpful, honest assistant.")!!)
        private set
    var hfToken by mutableStateOf(prefs.getString("hf", "")!!)
        private set

    private val engine = LlamaEngine(ctx)
    private var loadedPath: String? = null
    private var job: Job? = null

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    init {
        try {
            runCatching {
                val a = JSONArray(prefs.getString("online", "[]"))
                for (i in 0 until a.length()) onlineBots += OnlineCfg.from(a.getJSONObject(i))
            }
        } catch (e: Exception) {}
        try { refresh() } catch (e: Exception) {}
        // Show native lib error on first launch if any
        if (!engine.libLoaded) {
            errorMessage = engine.lastError ?: "Native library not loaded."
            showError = true
        }
    }

    private fun toast(msg: String) {
        Handler(Looper.getMainLooper()).post { Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() }
    }

    fun setSystem(s: String) { systemPrompt = s; prefs.edit().putString("sys", s).apply() }
    fun saveHfToken(s: String) { hfToken = s.trim(); prefs.edit().putString("hf", hfToken).apply() }

    fun refresh() {
        try {
            installed.clear()
            installed += (modelsDir.listFiles { f -> f.name.endsWith(".gguf") } ?: emptyArray()).sortedBy { it.name }
        } catch (e: Exception) {}
    }

    fun mmprojFile(fileName: String) = File(modelsDir, fileName.removeSuffix(".gguf") + ".mmproj")
    fun hasVisionFile(f: File) = false
    fun isInstalled(name: String, vision: Boolean = false) =
        File(modelsDir, name).exists()

    // ---------- model selection ----------
    fun selectOffline(f: File) {
        if (busy) return
        if (!engine.libLoaded) {
            toast("Native library not loaded on this device. Offline models cannot run.")
            return
        }
        viewModelScope.launch {
            try {
                busy = true; status = "Loading ${f.name}…"
                val ok = withContext(Dispatchers.Default) {
                    try {
                        if (loadedPath == f.path) true else {
                            engine.unload(); loadedPath = null
                            engine.load(f.path, null).also { if (it) loadedPath = f.path }
                        }
                    } catch (e: Exception) {
                        engine.lastError = "selectOffline: ${e.message}"
                        false
                    }
                }
                busy = false
                if (ok) {
                    visionLoaded = false
                    status = ""
                    current = Sel.Offline(f)
                    messages.clear()
                    pendingImage = null
                    screen = Screen.CHAT
                    toast("Model loaded: ${f.name.removeSuffix(".gguf")}")
                } else {
                    status = engine.lastError ?: "Could not load this model."
                    toast(status)
                }
            } catch (e: Exception) {
                busy = false
                status = "Error loading model: ${e.message}"
                toast(status)
            }
        }
    }

    fun selectOnline(c: OnlineCfg) {
        try {
            current = Sel.Online(c)
            messages.clear()
            pendingImage = null
            screen = Screen.CHAT
            toast("Online bot: ${c.name}")
        } catch (e: Exception) {}
    }

    fun deleteModel(f: File) {
        try {
            if (loadedPath == f.path) { engine.unload(); loadedPath = null }
            f.delete()
            File(f.path + ".part").delete()
            refresh()
        } catch (e: Exception) {}
    }

    fun saveOnline(c: OnlineCfg) {
        try {
            onlineBots += c
            persistOnline()
            screen = Screen.PICK
        } catch (e: Exception) {}
    }
    fun deleteOnline(c: OnlineCfg) {
        try {
            onlineBots.remove(c)
            persistOnline()
        } catch (e: Exception) {}
    }
    private fun persistOnline() {
        try {
            val a = JSONArray()
            onlineBots.forEach { a.put(it.toJson()) }
            prefs.edit().putString("online", a.toString()).apply()
        } catch (e: Exception) {}
    }

    // ---------- downloads ----------
    fun startDownload(url: String, fileName: String, mmprojUrl: String? = null) {
        if (dl.containsKey(fileName)) return
        dl[fileName] = 0f
        dlError = ""
        dlJobs[fileName] = viewModelScope.launch {
            try {
                val tok = if (url.contains("huggingface.co")) hfToken else ""
                val main = File(modelsDir, fileName)
                if (!main.exists()) {
                    toast("Downloading $fileName…")
                    Downloader.download(url, main, tok) { d, t ->
                        dl[fileName] = if (t > 0) d.toFloat() / t.toFloat() else -1f
                    }
                    toast("Download complete: $fileName")
                } else {
                    toast("Already installed: $fileName")
                }
                refresh()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { dlError = "$fileName: ${e.message}"; toast(dlError)
            } finally {
                dl.remove(fileName)
                dlJobs.remove(fileName)
            }
        }
    }
    fun cancelDownload(fileName: String) {
        try { dlJobs[fileName]?.cancel() } catch (e: Exception) {}
    }

    fun hfSearch(q: String) {
        viewModelScope.launch {
            try {
                hfBusy = true
                dlError = ""
                hfRepo = null
                hfFiles = emptyList()
                hfMmproj = null
                hfRepos = Hf.search(q.ifBlank { "uncensored" }, hfToken)
            } catch (e: Exception) {
                dlError = "Search failed: ${e.message}"
                toast(dlError)
            } finally {
                hfBusy = false
            }
        }
    }
    fun hfOpen(repo: String) {
        viewModelScope.launch {
            try {
                hfBusy = true
                dlError = ""
                hfRepo = repo
                val r = Hf.files(repo, hfToken)
                hfFiles = r.models
                hfMmproj = null
            } catch (e: Exception) {
                dlError = "Could not list files: ${e.message}"
                toast(dlError)
            } finally {
                hfBusy = false
            }
        }
    }

    // ---------- real-time info ----------
    private fun getDateTimeAnswer(): String {
        try {
            val now = Date()
            val sdf = SimpleDateFormat("EEEE, dd MMMM yyyy, hh:mm:ss a", Locale.getDefault())
            return "DATE: Current date & time: ${sdf.format(now)}\nTIMEZONE: ${TimeZone.getDefault().displayName}"
        } catch (e: Exception) {
            return "DATE: Unable to get current date/time"
        }
    }

    private suspend fun webSearch(query: String): String {
        return try {
            val url = "https://duckduckgo.com/html/?q=${java.net.URLEncoder.encode(query, "UTF-8")}"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36")
                .build()
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string() ?: return@use "No results found."
                val results = mutableListOf<String>()
                val pattern = java.util.regex.Pattern.compile(
                    "result__a[\\s\\S]*?>([^<]+)<[\\s\\S]*?result__snippet[\\s\\S]*?>([^<]+)<",
                    java.util.regex.Pattern.DOTALL
                )
                val matcher = pattern.matcher(body)
                var count = 0
                while (matcher.find() && count < 3) {
                    results.add("${matcher.group(1).trim()}: ${matcher.group(2).trim()}")
                    count++
                }
                if (results.isEmpty()) "No web results found for: $query" else results.joinToString("\n\n")
            }
        } catch (e: Exception) {
            "Web search failed: ${e.message}"
        }
    }

    // ---------- chat ----------
    fun attach(uri: Uri) {
        // Image support disabled in this stable build to prevent crashes
        status = "Image support disabled for stability."
        toast("Image support disabled for stability.")
    }
    fun clearImage() {
        try { pendingImage = null } catch (e: Exception) {}
    }
    fun stop() {
        try { job?.cancel() } catch (e: Exception) {}
    }

    private fun setReply(i: Int, t: String) {
        try {
            if (i in messages.indices) {
                messages[i] = messages[i].copy(text = t, apiText = t)
            }
        } catch (e: Exception) {}
    }

    fun send(text: String) {
        val sel = current
        if (sel == null) {
            toast("Please select a model first.")
            return
        }
        if (busy) {
            toast("Already processing. Please wait.")
            return
        }
        if (text.isBlank()) {
            toast("Please type a message.")
            return
        }

        // Real-time / system queries handled directly (no model needed)
        val lower = text.lowercase()
        val instantReply = when {
            lower.contains("date") || lower.contains("time") || lower.contains("year") || lower.contains("today") -> getDateTimeAnswer()
            lower.startsWith("search ") || lower.startsWith("web ") -> {
                val q = if (lower.startsWith("search ")) text.substringAfter("search ") else text.substringAfter("web ")
                runBlocking { webSearch(q) }
            }
            else -> null
        }

        if (instantReply != null) {
            viewModelScope.launch {
                try {
                    messages += Msg("user", text, text, null, null)
                    messages += Msg("assistant", instantReply, instantReply, null, null)
                } catch (e: Exception) {}
            }
            return
        }

        // Offline model chat
        if (sel is Sel.Offline) {
            if (!engine.libLoaded) {
                toast("Native library not loaded. Offline chat unavailable.")
                return
            }
            if (!engine.modelLoaded && loadedPath == null) {
                toast("No model loaded. Please download and select a model.")
                return
            }
        }

        job = viewModelScope.launch {
            var idx = -1
            busy = true
            var api = text
            try {
                messages += Msg("user", text, api, null, null)
                messages += Msg("assistant", "")
                idx = messages.lastIndex
                status = if (sel is Sel.Offline) "Thinking…" else ""
                val hist = messages.toList().dropLast(1)
                val sb = StringBuilder()
                when (sel) {
                    is Sel.Offline -> {
                        val err = withContext(Dispatchers.Default) {
                            try {
                                engine.generate(systemPrompt, hist, null) { tok ->
                                    sb.append(tok)
                                    status = ""
                                    setReply(idx, sb.toString())
                                    isActive
                                }
                            } catch (e: Exception) {
                                engine.lastError = "generate: ${e.message}"
                                "ERR:exception"
                            }
                        }
                        if (err == "ERR:context") {
                            setReply(idx, "Conversation too long for this model. Start a new chat.")
                            toast("Conversation too long.")
                        } else if (err == "ERR:nomodel") {
                            setReply(idx, "No model loaded. Please download and select a model first.")
                            toast("No model loaded.")
                        } else if (err == "ERR:nativelib") {
                            setReply(idx, "Native library not loaded on this device.")
                            toast("Native library not loaded.")
                        } else if (err.isNotEmpty() && err != "ERR:exception") {
                            setReply(idx, sb.toString() + "\n! $err")
                            toast("$err")
                        } else if (err == "ERR:exception") {
                            setReply(idx, sb.toString() + "\n! Native error: ${engine.lastError ?: "unknown"}")
                            toast("Native error: ${engine.lastError ?: "unknown"}")
                        }
                    }
                    is Sel.Online -> {
                        try {
                            OnlineEngine.stream(sel.cfg, systemPrompt, hist.takeLast(20)) { tok ->
                                sb.append(tok)
                                setReply(idx, sb.toString())
                            }
                        } catch (e: Exception) {
                            setReply(idx, "Online error: ${e.message}")
                            toast("Online error: ${e.message}")
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (idx >= 0) {
                    setReply(idx, "! ${e.message}")
                } else {
                    status = "! ${e.message}"
                }
                toast("Error: ${e.message}")
            } finally {
                busy = false
                status = ""
            }
        }
    }

    fun newChat() {
        try {
            stop()
            messages.clear()
            pendingImage = null
        } catch (e: Exception) {}
    }

    override fun onCleared() {
        try { engine.unload() } catch (e: Exception) {}
    }
}

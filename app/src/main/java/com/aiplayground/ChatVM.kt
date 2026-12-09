package com.aiplayground

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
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
import kotlin.concurrent.interval

class ChatVM(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("aip", 0)
    val modelsDir = File(app.filesDir, "models").apply { mkdirs() }

    var screen by mutableStateOf(Screen.PICK)
    var current by mutableStateOf<Sel?>(null)
    val messages = mutableStateListOf<Msg>()
    var busy by mutableStateOf(false)
    var status by mutableStateOf("")
    var pendingImage by mutableStateOf<Bitmap?>(null)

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

    private val engine = LlamaEngine()
    private var loadedPath: String? = null
    private var job: Job? = null

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    init {
        runCatching {
            val a = JSONArray(prefs.getString("online", "[]"))
            for (i in 0 until a.length()) onlineBots += OnlineCfg.from(a.getJSONObject(i))
        }
        refresh()
    }

    fun setSystem(s: String) { systemPrompt = s; prefs.edit().putString("sys", s).apply() }
    fun saveHfToken(s: String) { hfToken = s.trim(); prefs.edit().putString("hf", hfToken).apply() }

    fun refresh() {
        installed.clear()
        installed += (modelsDir.listFiles { f -> f.name.endsWith(".gguf") } ?: emptyArray()).sortedBy { it.name }
    }

    fun mmprojFile(fileName: String) = File(modelsDir, fileName.removeSuffix(".gguf") + ".mmproj")
    fun hasVisionFile(f: File) = mmprojFile(f.name).exists()
    fun isInstalled(name: String, vision: Boolean = false) =
        File(modelsDir, name).exists() && (!vision || mmprojFile(name).exists())

    // ---------- model selection ----------
    fun selectOffline(f: File) {
        if (busy) return
        viewModelScope.launch {
            busy = true; status = "Loading ${f.name}…"
            val ok = withContext(Dispatchers.Default) {
                if (loadedPath == f.path) true else {
                    engine.unload(); loadedPath = null
                    engine.load(f.path, mmprojFile(f.name).path).also { if (it) loadedPath = f.path }
                }
            }
            busy = false
            if (ok) { visionLoaded = engine.hasVision; status = ""; current = Sel.Offline(f); messages.clear(); pendingImage = null; screen = Screen.CHAT }
            else status = "Could not load this model (file damaged, unsupported, or not enough RAM)."
        }
    }

    fun selectOnline(c: OnlineCfg) {
        current = Sel.Online(c); messages.clear(); pendingImage = null; screen = Screen.CHAT
    }

    fun deleteModel(f: File) {
        if (loadedPath == f.path) { engine.unload(); loadedPath = null }
        f.delete(); mmprojFile(f.name).delete(); File(f.path + ".part").delete(); refresh()
    }

    fun saveOnline(c: OnlineCfg) {
        onlineBots += c; persistOnline(); screen = Screen.PICK
    }
    fun deleteOnline(c: OnlineCfg) { onlineBots.remove(c); persistOnline() }
    private fun persistOnline() {
        val a = JSONArray(); onlineBots.forEach { a.put(it.toJson()) }
        prefs.edit().putString("online", a.toString()).apply()
    }

    // ---------- downloads ----------
    fun startDownload(url: String, fileName: String, mmprojUrl: String? = null) {
        if (dl.containsKey(fileName)) return
        dl[fileName] = 0f; dlError = ""
        dlJobs[fileName] = viewModelScope.launch {
            try {
                val tok = if (url.contains("huggingface.co")) hfToken else ""
                val main = File(modelsDir, fileName)
                val wMain = if (mmprojUrl != null) 0.9f else 1f
                if (!main.exists()) Downloader.download(url, main, tok) { d, t ->
                    dl[fileName] = if (t > 0) wMain * d / t else -1f
                }
                if (mmprojUrl != null) {
                    val mm = mmprojFile(fileName)
                    if (!mm.exists()) Downloader.download(mmprojUrl, mm, tok) { d, t ->
                        dl[fileName] = if (t > 0) 0.9f + 0.1f * d / t else -1f
                    }
                }
                refresh()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { dlError = "$fileName: ${e.message}"
            } finally { dl.remove(fileName); dlJobs.remove(fileName) }
        }
    }
    fun cancelDownload(fileName: String) { dlJobs[fileName]?.cancel() }

    fun hfSearch(q: String) {
        viewModelScope.launch {
            hfBusy = true; dlError = ""; hfRepo = null; hfFiles = emptyList(); hfMmproj = null
            try { hfRepos = Hf.search(q.ifBlank { "uncensored" }, hfToken) }
            catch (e: Exception) { dlError = "Search failed: ${e.message}" }
            hfBusy = false
        }
    }
    fun hfOpen(repo: String) {
        viewModelScope.launch {
            hfBusy = true; dlError = ""; hfRepo = repo
            try { val r = Hf.files(repo, hfToken); hfFiles = r.models; hfMmproj = r.mmproj }
            catch (e: Exception) { dlError = "Could not list files: ${e.message}" }
            hfBusy = false
        }
    }

    // ---------- real-time info ----------
    private fun getDateTimeAnswer(): String {
        val now = Date()
        val sdf = SimpleDateFormat("EEEE, dd MMMM yyyy, hh:mm:ss a", Locale.getDefault())
        return "📅 Current date & time: ${sdf.format(now)}\n🌍 Timezone: ${TimeZone.getDefault().displayName}"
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
                // Simple extraction of result snippets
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
        viewModelScope.launch { pendingImage = withContext(Dispatchers.IO) { Vision.load(getApplication(), uri) } }
    }
    fun clearImage() { pendingImage = null }
    fun stop() { job?.cancel() }

    private fun setReply(i: Int, t: String) { if (i in messages.indices) messages[i] = messages[i].copy(text = t, apiText = t) }

    fun send(text: String) {
        val sel = current ?: return
        if (busy || (text.isBlank() && pendingImage == null)) return
        val img = pendingImage; pendingImage = null

        // Real-time / system queries handled directly
        val lower = text.lowercase()
        val instantReply = when {
            lower.contains("date") || lower.contains("time") || lower.contains("year") || lower.contains("today") -> getDateTimeAnswer()
            lower.startsWith("search ") || lower.startsWith("web ") || lower.contains("internet") -> {
                val q = if (lower.startsWith("search ")) text.substringAfter("search ") else
                    if (lower.startsWith("web ")) text.substringAfter("web ") else text
                runBlocking { webSearch(q) }
            }
            else -> null
        }

        if (instantReply != null) {
            viewModelScope.launch {
                messages += Msg("user", text, text, null, null)
                messages += Msg("assistant", instantReply, instantReply, null, null)
            }
            return
        }

        job = viewModelScope.launch {
            busy = true
            var idx = -1
            try {
                var api = text
                var b64: String? = null
                var genImage: Bitmap? = null
                if (img != null) {
                    val online = (sel as? Sel.Online)?.cfg
                    if (online != null && online.vision) {
                        b64 = withContext(Dispatchers.Default) { Vision.toBase64(img) }
                        if (api.isBlank()) api = "What is in this image?"
                    } else if (sel is Sel.Offline && engine.hasVision) {
                        genImage = img
                        if (api.isBlank()) api = "Describe this image in detail."
                    } else {
                        status = "Analyzing image…"
                        api = withContext(Dispatchers.Default) { Vision.describe(img) } +
                            "\n\nUser question: " + text.ifBlank { "What is in this image? Describe it." }
                    }
                }
                messages += Msg("user", text.ifBlank { "(image)" }, api, img, b64)
                messages += Msg("assistant", "")
                idx = messages.lastIndex
                status = if (sel is Sel.Offline) "Thinking…" else ""
                val hist = messages.toList().dropLast(1)
                val sb = StringBuilder()
                when (sel) {
                    is Sel.Offline -> {
                        val err = withContext(Dispatchers.Default) {
                            engine.generate(systemPrompt, hist, genImage) { tok ->
                                sb.append(tok); status = ""; setReply(idx, sb.toString()); isActive
                            }
                        }
                        if (err == "ERR:context") setReply(idx, "Conversation too long for this model. Start a new chat.")
                        else if (err.isNotEmpty()) setReply(idx, sb.toString() + "\n⚠ $err")
                    }
                    is Sel.Online -> OnlineEngine.stream(sel.cfg, systemPrompt, hist.takeLast(20)) { tok ->
                        sb.append(tok); setReply(idx, sb.toString())
                    }
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (idx >= 0) setReply(idx, "⚠ ${e.message}") else status = "⚠ ${e.message}"
            } finally { busy = false; status = "" }
        }
    }

    fun newChat() { stop(); messages.clear(); pendingImage = null }

    override fun onCleared() { engine.unload() }
}

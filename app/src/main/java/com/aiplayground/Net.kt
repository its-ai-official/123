package com.aiplayground

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

object Net {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()
}

object Downloader {
    /** Resumable download: data goes to <dest>.part, then renamed when complete. */
    suspend fun download(url: String, dest: File, token: String, onProgress: (Long, Long) -> Unit) =
        withContext(Dispatchers.IO) {
            val part = File(dest.path + ".part")
            val have = if (part.exists()) part.length() else 0L
            val req = Request.Builder().url(url).apply {
                if (have > 0) header("Range", "bytes=$have-")
                if (token.isNotBlank()) header("Authorization", "Bearer $token")
            }.build()
            Net.client.newCall(req).execute().use { r ->
                if (r.code == 416 && part.exists()) { part.renameTo(dest); return@use }
                if (!r.isSuccessful) error("HTTP ${r.code} (gated model? add a Hugging Face token)")
                val append = r.code == 206
                val body = r.body ?: error("empty response")
                val len = body.contentLength()
                val total = if (len < 0) -1L else len + if (append) have else 0L
                var done = if (append) have else 0L
                var last = 0L
                FileOutputStream(part, append).use { out ->
                    body.byteStream().use { inp ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            currentCoroutineContext().ensureActive()
                            if (done - last > 512 * 1024) { last = done; onProgress(done, total) }
                        }
                    }
                }
                onProgress(done, total)
                if (dest.exists()) dest.delete()
                part.renameTo(dest)
            }
        }
}

data class HfRepo(val id: String, val downloads: Long)
data class HfFile(val name: String, val size: Long)
data class HfFiles(val models: List<HfFile>, val mmproj: HfFile?)

object Hf {
    private fun get(url: String, token: String): String {
        val req = Request.Builder().url(url).apply {
            if (token.isNotBlank()) header("Authorization", "Bearer $token")
        }.build()
        Net.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            return r.body?.string() ?: ""
        }
    }

    suspend fun search(q: String, token: String): List<HfRepo> = withContext(Dispatchers.IO) {
        val enc = java.net.URLEncoder.encode(q, "UTF-8")
        val arr = JSONArray(get("https://huggingface.co/api/models?search=$enc&filter=gguf&sort=downloads&direction=-1&limit=30", token))
        (0 until arr.length()).map { arr.getJSONObject(it) }.map { HfRepo(it.getString("id"), it.optLong("downloads")) }
    }

    suspend fun files(repo: String, token: String): HfFiles = withContext(Dispatchers.IO) {
        val sib = JSONObject(get("https://huggingface.co/api/models/$repo?blobs=true", token)).optJSONArray("siblings") ?: JSONArray()
        val all = (0 until sib.length()).map { sib.getJSONObject(it) }
            .map { HfFile(it.getString("rfilename"), it.optLong("size")) }
            .filter { it.name.endsWith(".gguf") }
        val mm = all.filter { it.name.contains("mmproj") }
        HfFiles(
            all.filter { !it.name.contains("mmproj") && !Regex("-\\d{5}-of-\\d{5}").containsMatchIn(it.name) }.sortedBy { it.size },
            mm.firstOrNull { it.name.contains("Q8_0", true) } ?: mm.firstOrNull { it.name.contains("f16", true) } ?: mm.firstOrNull()
        )
    }

    fun url(repo: String, file: String) = "https://huggingface.co/$repo/resolve/main/$file"
}

object OnlineEngine {
    /** Streams a reply from any OpenAI-compatible /chat/completions endpoint. */
    suspend fun stream(cfg: OnlineCfg, system: String, history: List<Msg>, onToken: (String) -> Unit) =
        withContext(Dispatchers.IO) {
            val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system))
            for (m in history) {
                val o = JSONObject().put("role", m.role)
                if (m.role == "user" && m.b64 != null && cfg.vision) {
                    o.put("content", JSONArray()
                        .put(JSONObject().put("type", "text").put("text", m.apiText))
                        .put(JSONObject().put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,${m.b64}"))))
                } else o.put("content", m.apiText)
                msgs.put(o)
            }
            val body = JSONObject().put("model", cfg.model).put("messages", msgs).put("stream", true)
            val req = Request.Builder().url(cfg.baseUrl.trimEnd('/') + "/chat/completions")
                .header("Authorization", "Bearer ${cfg.apiKey}")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            val call = Net.client.newCall(req)
            val handle = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
            try {
                call.execute().use { r ->
                    if (!r.isSuccessful) error("HTTP ${r.code}: ${r.body?.string()?.take(300)}")
                    val src = r.body!!.source()
                    while (!src.exhausted()) {
                        currentCoroutineContext().ensureActive()
                        val line = src.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val d = line.removePrefix("data:").trim()
                        if (d == "[DONE]") break
                        val delta = runCatching {
                            JSONObject(d).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
                        }.getOrNull() ?: continue
                        if (!delta.isNull("content")) {
                            val t = delta.optString("content", "")
                            if (t.isNotEmpty()) onToken(t)
                        }
                    }
                }
            } finally { handle?.dispose() }
        }
}

object Vision {
    fun load(ctx: Context, uri: Uri): Bitmap? {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var s = 1
        while (bounds.outWidth / s > 2048 || bounds.outHeight / s > 2048) s *= 2
        return cr.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s })
        }
    }

    fun toBase64(bmp: Bitmap): String {
        val f = 1024f / maxOf(bmp.width, bmp.height)
        val b = if (f < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * f).toInt(), (bmp.height * f).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun toRgb(bmp: Bitmap, maxSide: Int = 672): Triple<ByteArray, Int, Int> {
        val f = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
        val b = if (f < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * f).toInt().coerceAtLeast(1), (bmp.height * f).toInt().coerceAtLeast(1), true) else bmp
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val out = ByteArray(px.size * 3)
        for (i in px.indices) {
            val c = px[i]
            out[i * 3] = (c shr 16).toByte(); out[i * 3 + 1] = (c shr 8).toByte(); out[i * 3 + 2] = c.toByte()
        }
        return Triple(out, b.width, b.height)
    }

    /** Offline fallback (text-only models): ML Kit labels + OCR text, turned into a text description for any chatbot. */
    suspend fun describe(bmp: Bitmap): String {
        val img = InputImage.fromBitmap(bmp, 0)
        val labels = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.5f).build())
            .process(img).await().sortedByDescending { it.confidence }.take(15)
        val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(img).await().text.trim()
        return buildString {
            append("[The user attached an image. You cannot see it directly; an on-device recognizer reports: ")
            append(if (labels.isEmpty()) "no confident objects detected" else
                "objects/scenes = " + labels.joinToString(", ") { "${it.text} (${(it.confidence * 100).toInt()}%)" })
            if (text.isNotEmpty()) append("; text found in image = \"${text.take(1500)}\"")
            append(". Answer using this information and say so if it is not enough.]")
        }
    }
}

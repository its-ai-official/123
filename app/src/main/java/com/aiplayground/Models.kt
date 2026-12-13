package com.aiplayground

import android.graphics.Bitmap
import org.json.JSONObject
import java.io.File

enum class Screen { PICK, DOWNLOAD, ADD_ONLINE, CHAT }

data class Msg(
    val role: String,
    val text: String,              // what the user sees
    val apiText: String = text,    // what the model receives
    val image: Bitmap? = null,
    val b64: String? = null        // JPEG base64, only for online vision models
)

data class OnlineCfg(val name: String, val baseUrl: String, val apiKey: String, val model: String, val vision: Boolean) {
    fun toJson() = JSONObject().put("name", name).put("baseUrl", baseUrl).put("apiKey", apiKey)
        .put("model", model).put("vision", vision)
    companion object {
        fun from(o: JSONObject) = OnlineCfg(o.getString("name"), o.getString("baseUrl"), o.getString("apiKey"),
            o.getString("model"), o.optBoolean("vision"))
    }
}

sealed interface Sel {
    val label: String
    data class Offline(val file: File) : Sel { override val label get() = file.name.removeSuffix(".gguf") }
    data class Online(val cfg: OnlineCfg) : Sel { override val label get() = cfg.name }
}

data class Cat(val name: String, val desc: String, val mb: Int, val url: String, val uncensored: Boolean = false,
               val mmprojUrl: String? = null) {
    val file: String get() = url.substringAfterLast('/')
}

// Direct-download GGUF models (Hugging Face). If a link ever 404s, use the Search or Custom URL tab.
val CATALOG = listOf(
    // 👁 Vision models: one click downloads BOTH the model and its image encoder (mmproj)
    Cat("SmolVLM 500M (vision)", "Tiny and fast. Sees photos. Good for 4 GB RAM phones.", 550,
        "https://huggingface.co/ggml-org/SmolVLM-500M-Instruct-GGUF/resolve/main/SmolVLM-500M-Instruct-Q8_0.gguf",
        mmprojUrl = "https://huggingface.co/ggml-org/SmolVLM-500M-Instruct-GGUF/resolve/main/mmproj-SmolVLM-500M-Instruct-Q8_0.gguf"),
    Cat("Qwen2.5-VL 3B (vision)", "Best all-round photo understanding + OCR. 6 GB+ RAM.", 2700,
        "https://huggingface.co/ggml-org/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf",
        mmprojUrl = "https://huggingface.co/ggml-org/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf"),
    Cat("Gemma 3 4B (vision)", "Google's multimodal model, strong chat. 8 GB RAM.", 3400,
        "https://huggingface.co/ggml-org/gemma-3-4b-it-GGUF/resolve/main/gemma-3-4b-it-Q4_K_M.gguf",
        mmprojUrl = "https://huggingface.co/ggml-org/gemma-3-4b-it-GGUF/resolve/main/mmproj-model-f16.gguf"),
    Cat("Llama 3.2 1B Instruct", "Fast and tiny. Good for phones with 4 GB RAM.", 808,
        "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf"),
    Cat("Llama 3.2 3B Instruct", "Better quality. Wants 6 GB+ RAM.", 2020,
        "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf"),
    Cat("Qwen 2.5 1.5B Instruct", "Multilingual, good at code and reasoning for its size.", 1100,
        "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf"),
    Cat("Qwen 2.5 3B Instruct", "Stronger Qwen. 6 GB+ RAM.", 2100,
        "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf"),
    Cat("Gemma 2 2B IT", "Google's small chat model.", 1710,
        "https://huggingface.co/bartowski/gemma-2-2b-it-GGUF/resolve/main/gemma-2-2b-it-Q4_K_M.gguf"),
    Cat("Phi-3.5 Mini Instruct", "Microsoft 3.8B, strong reasoning. 8 GB RAM.", 2390,
        "https://huggingface.co/bartowski/Phi-3.5-mini-instruct-GGUF/resolve/main/Phi-3.5-mini-instruct-Q4_K_M.gguf"),
    Cat("Dolphin 3.0 Llama 3.2 1B", "Uncensored. Small and fast.", 808,
        "https://huggingface.co/bartowski/Dolphin3.0-Llama3.2-1B-GGUF/resolve/main/Dolphin3.0-Llama3.2-1B-Q4_K_M.gguf", true),
    Cat("Dolphin 3.0 Llama 3.2 3B", "Uncensored. Better quality.", 2020,
        "https://huggingface.co/bartowski/Dolphin3.0-Llama3.2-3B-GGUF/resolve/main/Dolphin3.0-Llama3.2-3B-Q4_K_M.gguf", true),
    Cat("Llama 3.2 3B Uncensored", "Uncensored fine-tune of Llama 3.2 3B.", 2020,
        "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-uncensored-GGUF/resolve/main/Llama-3.2-3B-Instruct-uncensored-Q4_K_M.gguf", true),
)

val ONLINE_PRESETS = listOf(
    Triple("OpenRouter", "https://openrouter.ai/api/v1", "meta-llama/llama-3.3-70b-instruct:free"),
    Triple("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
    Triple("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.0-flash"),
    Triple("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
)

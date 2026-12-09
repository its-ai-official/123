package com.aiplayground

import android.graphics.Bitmap
import java.io.File

class LlamaEngine {
    fun interface TokenCb { fun onToken(t: String): Boolean }

    private external fun nativeLoad(path: String): Long
    private external fun nativeFree(h: Long)
    // Vision not supported in this stable build
    private external fun nativeLoadVision(model: Long, path: String): Long
    private external fun nativeFreeVision(v: Long)
    private external fun nativeGenerate(h: Long, roles: Array<String>, contents: Array<String>, maxTokens: Int,
                                        temp: Float, nCtx: Int, threads: Int, vision: Long,
                                        rgb: ByteArray?, w: Int, hgt: Int, cb: TokenCb): String

    private var handle = 0L
    private var vision = 0L
    val hasVision get() = false
    var lastError: String? = null

    fun load(path: String, mmproj: String?): Boolean {
        lastError = null
        try {
            unload()
            handle = nativeLoad(path)
            if (handle == 0L) {
                lastError = "Native load returned 0 (model file may be corrupted or unsupported)"
                return false
            }
            return true
        } catch (e: Exception) {
            handle = 0L
            lastError = "Native load crashed: ${e.message}"
            return false
        }
    }

    fun unload() {
        try {
            if (vision != 0L) { nativeFreeVision(vision); vision = 0L }
        } catch (e: Exception) { vision = 0L }
        try {
            if (handle != 0L) { nativeFree(handle); handle = 0L }
        } catch (e: Exception) { handle = 0L }
    }

    /** Blocking. Returns "" on success or an "ERR:..." code. Call from a background thread. */
    fun generate(system: String, history: List<Msg>, image: Bitmap?, temp: Float = 0.7f,
                 onToken: (String) -> Boolean): String {
        lastError = null
        try {
            if (handle == 0L) return "ERR:nomodel"
            val h = history.takeLast(10)
            val roles = (listOf("system") + h.map { it.role }).toTypedArray()
            val contents = (listOf(system) + h.map { it.apiText }).toTypedArray()
            val threads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 4)
            return nativeGenerate(handle, roles, contents, 512, temp, 2048, threads, 0,
                null, 0, 0, TokenCb { onToken(it) })
        } catch (e: Exception) {
            lastError = "Native generate crashed: ${e.message}"
            return "ERR:native: ${e.message}"
        }
    }

    companion object {
        init {
            try {
                System.loadLibrary("aiplayground")
            } catch (e: UnsatisfiedLinkError) {
                // Native lib not available — offline models won't work, but app won't crash
            } catch (e: Exception) {
                // Any other load error — app won't crash
            }
        }
    }
}

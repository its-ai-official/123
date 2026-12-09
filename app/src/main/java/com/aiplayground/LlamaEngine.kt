package com.aiplayground

import android.graphics.Bitmap
import java.io.File

class LlamaEngine {
    fun interface TokenCb { fun onToken(t: String): Boolean }

    private external fun nativeLoad(path: String): Long
    private external fun nativeFree(h: Long)
    // Vision not supported in this build
    private external fun nativeLoadVision(model: Long, path: String): Long
    private external fun nativeFreeVision(v: Long)
    private external fun nativeGenerate(h: Long, roles: Array<String>, contents: Array<String>, maxTokens: Int,
                                        temp: Float, nCtx: Int, threads: Int, vision: Long,
                                        rgb: ByteArray?, w: Int, hgt: Int, cb: TokenCb): String

    private var handle = 0L
    private var vision = 0L
    val hasVision get() = false

    fun load(path: String, mmproj: String?): Boolean {
        unload()
        handle = nativeLoad(path)
        if (handle == 0L) return false
        return true
    }

    fun unload() {
        if (vision != 0L) { nativeFreeVision(vision); vision = 0L }
        if (handle != 0L) { nativeFree(handle); handle = 0L }
    }

    /** Blocking. Returns "" on success or an "ERR:..." code. Call from a background thread. */
    fun generate(system: String, history: List<Msg>, image: Bitmap?, temp: Float = 0.7f,
                 onToken: (String) -> Boolean): String {
        if (handle == 0L) return "ERR:nomodel"
        val h = history.takeLast(10)
        val roles = (listOf("system") + h.map { it.role }).toTypedArray()
        val contents = (listOf(system) + h.map { it.apiText }).toTypedArray()
        val threads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 6)
        return nativeGenerate(handle, roles, contents, 1024, temp, 4096, threads, 0,
            null, 0, 0, TokenCb { onToken(it) })
    }

    companion object {
        init {
            try {
                System.loadLibrary("aiplayground")
            } catch (e: UnsatisfiedLinkError) {
                // Native lib not available — offline models won't work, but app won't crash
            }
        }
    }
}

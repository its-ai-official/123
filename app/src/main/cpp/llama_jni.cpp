#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <atomic>
#include <algorithm>
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#define TAG "AIPlayground"
static std::atomic<bool> g_init{false};

// Returns length of the prefix that is complete, valid UTF-8 (bad bytes become '?').
static size_t valid_utf8_prefix(std::string &s) {
    size_t i = 0, n = s.size();
    while (i < n) {
        unsigned char c = (unsigned char) s[i];
        size_t len = c < 0x80 ? 1 : (c >> 5) == 6 ? 2 : (c >> 4) == 14 ? 3 : (c >> 3) == 30 ? 4 : 0;
        if (len == 0) { s[i] = '?'; i++; continue; }
        if (i + len > n) break;
        bool ok = true;
        for (size_t k = 1; k < len; k++) if (((unsigned char) s[i + k] >> 6) != 2) ok = false;
        if (!ok) { s[i] = '?'; i++; continue; }
        i += len;
    }
    return i;
}

static std::string jstr(JNIEnv *env, jstring js) {
    const char *c = env->GetStringUTFChars(js, nullptr);
    std::string r(c ? c : "");
    if (c) env->ReleaseStringUTFChars(js, c);
    return r;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_aiplayground_LlamaEngine_nativeLoad(JNIEnv *env, jobject, jstring path) {
    if (!g_init.exchange(true)) llama_backend_init();
    std::string p = jstr(env, path);
    llama_model_params mp = llama_model_default_params();
    mp.use_mmap = true;
    llama_model *m = llama_model_load_from_file(p.c_str(), mp);
    return (jlong) m;
}

extern "C" JNIEXPORT void JNICALL
Java_com_aiplayground_LlamaEngine_nativeFree(JNIEnv *, jobject, jlong h) {
    if (h) llama_model_free((llama_model *) h);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_aiplayground_LlamaEngine_nativeLoadVision(JNIEnv *env, jobject, jlong model, jstring path) {
    std::string p = jstr(env, path);
    mtmd_context_params mp = mtmd_context_params_default();
    mp.use_gpu = false;
    mp.print_timings = false;
    mp.n_threads = 4;
    return (jlong) mtmd_init_from_file(p.c_str(), (const llama_model *) model, mp);
}

extern "C" JNIEXPORT void JNICALL
Java_com_aiplayground_LlamaEngine_nativeFreeVision(JNIEnv *, jobject, jlong v) {
    if (v) mtmd_free((mtmd_context *) v);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_aiplayground_LlamaEngine_nativeGenerate(JNIEnv *env, jobject, jlong handle,
        jobjectArray roles, jobjectArray contents, jint maxTokens, jfloat temp,
        jint nCtx, jint nThreads, jlong vision, jbyteArray rgb, jint iw, jint ih, jobject cb) {
    auto *model = (llama_model *) handle;
    const llama_vocab *vocab = llama_model_get_vocab(model);
    const bool useImg = vision != 0 && rgb != nullptr;
    int n = env->GetArrayLength(roles);
    std::vector<std::string> rs(n), cs(n);
    std::vector<llama_chat_message> msgs(n);
    for (int i = 0; i < n; i++) {
        auto r = (jstring) env->GetObjectArrayElement(roles, i);
        auto c = (jstring) env->GetObjectArrayElement(contents, i);
        rs[i] = jstr(env, r); cs[i] = jstr(env, c);
        env->DeleteLocalRef(r); env->DeleteLocalRef(c);
    }
    if (useImg && n > 0) cs[n - 1] = std::string(mtmd_default_marker()) + "\n" + cs[n - 1];
    for (int i = 0; i < n; i++) msgs[i] = {rs[i].c_str(), cs[i].c_str()};

    std::string prompt;
    const char *tmpl = llama_model_chat_template(model, nullptr);
    if (tmpl) {
        std::vector<char> buf(16384);
        int len = llama_chat_apply_template(tmpl, msgs.data(), n, true, buf.data(), (int) buf.size());
        if (len > (int) buf.size()) {
            buf.resize(len);
            len = llama_chat_apply_template(tmpl, msgs.data(), n, true, buf.data(), (int) buf.size());
        }
        if (len > 0) prompt.assign(buf.data(), len);
    }
    if (prompt.empty()) {  // fallback: ChatML
        for (int i = 0; i < n; i++) prompt += "<|im_start|>" + rs[i] + "\n" + cs[i] + "<|im_end|>\n";
        prompt += "<|im_start|>assistant\n";
    }

    std::vector<llama_token> toks;
    int nt = 0;
    if (!useImg) {
        nt = -llama_tokenize(vocab, prompt.c_str(), (int) prompt.size(), nullptr, 0, true, true);
        if (nt <= 0) return env->NewStringUTF("ERR:tokenize");
        if (nt + maxTokens > nCtx) return env->NewStringUTF("ERR:context");
        toks.resize(nt);
        llama_tokenize(vocab, prompt.c_str(), (int) prompt.size(), toks.data(), (int) toks.size(), true, true);
    }

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = nCtx; cp.n_batch = 512; cp.n_threads = nThreads; cp.n_threads_batch = nThreads;
    if (useImg) { cp.n_batch = 1024; cp.n_ubatch = 1024; }
    llama_context *ctx = llama_init_from_model(model, cp);
    if (!ctx) return env->NewStringUTF("ERR:ctx");

    llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (temp <= 0.01f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    std::string err;
    llama_pos n_past = 0;
    if (useImg) {
        jbyte *data = env->GetByteArrayElements(rgb, nullptr);
        mtmd_bitmap *bmp = mtmd_bitmap_init((uint32_t) iw, (uint32_t) ih, (const unsigned char *) data);
        mtmd_input_chunks *chunks = mtmd_input_chunks_init();
        mtmd_input_text it;
        it.text = prompt.c_str(); it.add_special = true; it.parse_special = true;
        const mtmd_bitmap *bmps[1] = {bmp};
        if (mtmd_tokenize((mtmd_context *) vision, chunks, &it, bmps, 1) != 0) err = "ERR:image";
        else if (mtmd_helper_eval_chunks((mtmd_context *) vision, ctx, chunks, 0, 0, 1024, true, &n_past) != 0)
            err = "ERR:image-eval (context too small or out of memory)";
        mtmd_input_chunks_free(chunks);
        mtmd_bitmap_free(bmp);
        env->ReleaseByteArrayElements(rgb, data, JNI_ABORT);
    } else {
        for (int i = 0; i < nt && err.empty(); i += 512) {
            int c = std::min(512, nt - i);
            llama_batch b = llama_batch_get_one(toks.data() + i, c);
            if (llama_decode(ctx, b) != 0) err = "ERR:decode";
        }
        n_past = nt;
    }

    jclass cls = env->GetObjectClass(cb);
    jmethodID mid = env->GetMethodID(cls, "onToken", "(Ljava/lang/String;)Z");
    llama_batch nb = llama_batch_init(1, 0, 1);
    std::string pending;
    for (int i = 0; i < maxTokens && err.empty(); i++) {
        llama_token t = llama_sampler_sample(smpl, ctx, -1);
        if (llama_vocab_is_eog(vocab, t)) break;
        char piece[256];
        int pl = llama_token_to_piece(vocab, t, piece, sizeof(piece), 0, false);
        if (pl > 0) pending.append(piece, pl);
        size_t ok = valid_utf8_prefix(pending);
        if (ok > 0) {
            std::string out = pending.substr(0, ok);
            pending.erase(0, ok);
            jstring js = env->NewStringUTF(out.c_str());
            jboolean cont = env->CallBooleanMethod(cb, mid, js);
            env->DeleteLocalRef(js);
            if (!cont) break;
        }
        nb.n_tokens = 1; nb.token[0] = t; nb.pos[0] = n_past; nb.n_seq_id[0] = 1;
        nb.seq_id[0][0] = 0; nb.logits[0] = true;
        if (llama_decode(ctx, nb) != 0) { err = "ERR:decode"; }
        n_past++;
    }
    llama_batch_free(nb);
    llama_sampler_free(smpl);
    llama_free(ctx);
    return env->NewStringUTF(err.c_str());
}

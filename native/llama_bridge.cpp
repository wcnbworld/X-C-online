#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <cctype>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

#define LOG_TAG "xc-llama-jni"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_err_mu;
std::string g_last_error;
std::string g_last_warn;
bool g_backend_ready = false;

bool is_blank(const std::string &s) {
    for (unsigned char c : s) {
        if (!std::isspace(c)) return false;
    }
    return true;
}

void clear_errors() {
    std::lock_guard<std::mutex> lock(g_err_mu);
    g_last_error.clear();
    g_last_warn.clear();
}

void set_last_error(const std::string &msg) {
    std::lock_guard<std::mutex> lock(g_err_mu);
    g_last_error = msg;
}

void append_log(std::string &dst, const char *text) {
    if (!text) return;
    std::string s(text);
    if (is_blank(s)) return;
    std::lock_guard<std::mutex> lock(g_err_mu);
    if (dst.size() < 900) {
        if (!dst.empty() && dst.back() != '\n') dst += '\n';
        dst += s;
    }
}

void llama_log_cb(enum ggml_log_level level, const char *text, void *) {
    if (!text) return;
    if (level == GGML_LOG_LEVEL_ERROR) {
        LOGE("%s", text);
        append_log(g_last_error, text);
    } else if (level == GGML_LOG_LEVEL_WARN) {
        append_log(g_last_warn, text);
    }
}

std::string build_diag_error(const char *stage) {
    std::lock_guard<std::mutex> lock(g_err_mu);
    if (!is_blank(g_last_error)) {
        return std::string("[") + stage + "] " + g_last_error;
    }
    if (!is_blank(g_last_warn)) {
        return std::string("[") + stage + " warn] " + g_last_warn;
    }
    return std::string("[") + stage + "] returned null (backends=" +
        std::to_string(ggml_backend_reg_count()) + ")";
}

struct LlamaCtx {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    int n_threads = 4;
    uint32_t n_batch = 256;
    std::vector<llama_token> prompt_tokens;
};

std::string jstr(JNIEnv *env, jstring s) {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

std::string json_escape(const std::string &in) {
    std::string o;
    o.reserve(in.size() + 8);
    for (unsigned char c : in) {
        switch (c) {
            case '"':  o += "\\\""; break;
            case '\\': o += "\\\\"; break;
            case '\n': o += "\\n";  break;
            case '\r': o += "\\r";  break;
            case '\t': o += "\\t";  break;
            default:
                if (c < 0x20) {
                    o += ' ';
                } else {
                    o += static_cast<char>(c);
                }
                break;
        }
    }
    return o;
}

std::vector<llama_token> tokenize(const llama_vocab *vocab, const std::string &text,
                                  bool add_special, bool parse_special) {
    int n = -llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()),
                            nullptr, 0, add_special, parse_special);
    if (n <= 0) return {};
    std::vector<llama_token> tokens(static_cast<size_t>(n));
    int check = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()),
                               tokens.data(), static_cast<int32_t>(tokens.size()),
                               add_special, parse_special);
    if (check < 0) tokens.clear();
    return tokens;
}

std::string token_to_piece(const llama_vocab *vocab, llama_token token) {
    char buf[256];
    int n = llama_token_to_piece(vocab, token, buf, sizeof(buf), 0, false);
    if (n < 0) return {};
    return std::string(buf, static_cast<size_t>(n));
}

bool has_trailing_repeat(const std::string &s, size_t &trim_to) {
    if (s.size() < 36) return false;
    for (size_t unit = 18; unit <= 48 && unit * 2 <= s.size(); unit += 3) {
        if (s.compare(s.size() - unit, unit, s, s.size() - unit * 2, unit) == 0) {
            trim_to = s.size() - unit;
            return true;
        }
    }
    return false;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_requiem_gametr_XcLlamaJni_nativeLoadModel(
        JNIEnv *env, jclass, jstring path, jint nCtx, jint nThreads) {
    clear_errors();
    if (!g_backend_ready) {
        llama_log_set(llama_log_cb, nullptr);
        llama_backend_init();
        g_backend_ready = true;
    }
    std::string model_path = jstr(env, path);
    if (model_path.empty()) {
        set_last_error("model path is empty");
        return 0;
    }

    auto *h = new LlamaCtx();
    h->n_threads = nThreads > 0 ? nThreads : 4;

    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    h->model = llama_model_load_from_file(model_path.c_str(), mp);
    if (!h->model) {
        set_last_error(build_diag_error("load_model"));
        delete h;
        return 0;
    }

    const uint32_t target_ctx = static_cast<uint32_t>(nCtx >= 256 ? nCtx : 768);
    const uint32_t candidates[] = { target_ctx, 512, 384 };
    for (uint32_t try_ctx : candidates) {
        if (try_ctx > target_ctx) continue;
        llama_context_params cp = llama_context_default_params();
        cp.n_ctx = try_ctx;
        cp.n_batch = std::min<uint32_t>(256, try_ctx);
        cp.n_ubatch = cp.n_batch;
        cp.n_threads = h->n_threads;
        cp.n_threads_batch = h->n_threads;
        h->ctx = llama_init_from_model(h->model, cp);
        if (h->ctx) {
            h->n_batch = cp.n_batch;
            LOGI("loaded model: %s (ctx=%u, batch=%u, threads=%d)",
                 model_path.c_str(), cp.n_ctx, cp.n_batch, h->n_threads);
            return reinterpret_cast<jlong>(h);
        }
    }

    set_last_error(build_diag_error("init_ctx"));
    llama_model_free(h->model);
    delete h;
    return 0;
}

JNIEXPORT jstring JNICALL
Java_com_requiem_gametr_XcLlamaJni_nativeGetLastError(JNIEnv *env, jclass) {
    std::lock_guard<std::mutex> lock(g_err_mu);
    return env->NewStringUTF(g_last_error.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_requiem_gametr_XcLlamaJni_nativeComplete(
        JNIEnv *env, jclass, jlong handle, jstring prompt, jint maxTokens, jint threads, jobject progress) {
    auto *h = reinterpret_cast<LlamaCtx *>(handle);
    if (!h || !h->ctx || !h->model) {
        return env->NewStringUTF("{\"text\":\"\",\"error\":\"model not loaded\"}");
    }

    jmethodID on_tokens = nullptr;
    if (progress) {
        jclass cls = env->GetObjectClass(progress);
        if (!cls) return nullptr;
        on_tokens = env->GetMethodID(cls, "onTokens", "([BIJ)Z");
        env->DeleteLocalRef(cls);
        if (!on_tokens) return nullptr;
    }
    llama_set_n_threads(h->ctx, threads, threads);
    const llama_vocab *vocab = llama_model_get_vocab(h->model);
    const std::string text = jstr(env, prompt);


    std::vector<llama_token> tokens = tokenize(vocab, text, false, true);
    if (tokens.empty()) {
        return env->NewStringUTF("{\"text\":\"\",\"error\":\"tokenize failed\"}");
    }

    // Prevent n_ctx overflow: preserve the trailing assistant-turn marker if prompt is too long.
    const uint32_t ctx_limit = llama_n_ctx(h->ctx);
    const size_t max_prompt = ctx_limit > 96 ? static_cast<size_t>(ctx_limit - 96) : static_cast<size_t>(ctx_limit / 2);
    if (tokens.size() > max_prompt && max_prompt > 8) {
        llama_token tail = tokens.back();
        tokens.resize(max_prompt - 1);
        tokens.push_back(tail);
    }

    llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(
        llama_vocab_n_tokens(vocab),
        48,     // penalty_last_n
        1.15f,  // penalty_repeat: kills 1.25-bit repetition loops
        0.0f,   // penalty_freq
        0.0f    // penalty_present
    ));
    llama_sampler_chain_add(smpl, llama_sampler_init_greedy());

    const int64_t t0 = llama_time_us();
    // Retain only the exact common prompt prefix. Re-evaluate at least one
    // token for fresh logits and discard every generated token from last turn.
    auto memory = llama_get_memory(h->ctx);
    size_t shared = 0;
    while (shared < h->prompt_tokens.size() && shared + 1 < tokens.size()
           && tokens[shared] == h->prompt_tokens[shared]) {
        ++shared;
    }
    h->prompt_tokens.clear();
    if (!shared || llama_memory_seq_pos_min(memory, 0) != 0 ||
        !llama_memory_seq_rm(memory, 0, static_cast<llama_pos>(shared), -1) ||
        llama_memory_seq_pos_max(memory, 0) != static_cast<llama_pos>(shared - 1)) {
        llama_memory_clear(memory, false);
        shared = 0;
    }
    const size_t chunk = std::max<size_t>(1, h->n_batch);
    for (size_t pos = shared; pos < tokens.size(); pos += chunk) {
        int32_t n_eval = static_cast<int32_t>(std::min(chunk, tokens.size() - pos));
        llama_batch batch = llama_batch_get_one(tokens.data() + pos, n_eval);
        if (llama_decode(h->ctx, batch) != 0) {
            llama_sampler_free(smpl);
            return env->NewStringUTF("{\"text\":\"\",\"error\":\"prompt decode failed\"}");
        }
    }
    h->prompt_tokens = tokens;
    const int64_t t1 = llama_time_us();

    std::string out;
    int n_gen = 0;
    bool timed_out = false;
    int64_t last_update = 0;
    const int max_room = static_cast<int>(ctx_limit) - static_cast<int>(tokens.size()) - 2;
    const int req_limit = maxTokens > 0 ? maxTokens : 160;
    const int limit = std::max(1, std::min(req_limit, max_room));
    const int64_t deadline_us = t1 + 14000000; // 14s generation cap after prompt eval

    while (n_gen < limit) {
        llama_token id = llama_sampler_sample(smpl, h->ctx, -1);
        if (llama_vocab_is_eog(vocab, id)) break;
        llama_sampler_accept(smpl, id);
        std::string piece = token_to_piece(vocab, id);
        if (piece.find("<｜hy_place▁holder▁no▁2｜>") != std::string::npos ||
            piece.find("<｜hy_User｜>") != std::string::npos ||
            piece.find("<｜hy_Assistant｜>") != std::string::npos ||
            piece.find("<|im_end|>") != std::string::npos ||
            piece.find("<|endoftext|>") != std::string::npos) {
            break;
        }
        out += piece;
        ++n_gen;
        size_t trim_to = 0;
        if (n_gen >= 12 && has_trailing_repeat(out, trim_to)) {
            out.resize(trim_to);
            break;
        }
        if (!out.empty() && llama_time_us() > deadline_us) {
            timed_out = true;
            break;
        }
        const int64_t now = llama_time_us();
        if (on_tokens && (n_gen == 1 || now - last_update >= 60000)) {
            last_update = now;
            // A token may end part-way through a UTF-8 code point.
            jbyteArray bytes = env->NewByteArray(static_cast<jsize>(out.size()));
            if (!bytes) {
                llama_sampler_free(smpl);
                return nullptr;
            }
            env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(out.size()),
                                    reinterpret_cast<const jbyte *>(out.data()));
            jboolean keep_going = env->CallBooleanMethod(progress, on_tokens, bytes, n_gen,
                                                         static_cast<jlong>((now - t1) / 1000));
            env->DeleteLocalRef(bytes);
            if (env->ExceptionCheck() || !keep_going) {
                llama_sampler_free(smpl);
                return nullptr;
            }
        }
        llama_batch nb = llama_batch_get_one(&id, 1);
        if (llama_decode(h->ctx, nb) != 0) {
            h->prompt_tokens.clear();
            llama_sampler_free(smpl);
            return env->NewStringUTF("{\"text\":\"\",\"error\":\"generation decode failed\"}");
        }
    }
    const int64_t t2 = llama_time_us();
    llama_sampler_free(smpl);

    const long prompt_ms = static_cast<long>((t1 - t0) / 1000);
    const long gen_ms = static_cast<long>((t2 - t1) / 1000);
    std::string json = "{\"text\":\"" + json_escape(out) +
        "\",\"tokensGenerated\":" + std::to_string(n_gen) +
        ",\"incomplete\":" + (timed_out || n_gen == limit ? "true" : "false") +
        ",\"promptEvalTimeMs\":" + std::to_string(prompt_ms) +
        ",\"generateTimeMs\":" + std::to_string(gen_ms) + "}";
    return env->NewStringUTF(json.c_str());
}

JNIEXPORT void JNICALL
Java_com_requiem_gametr_XcLlamaJni_nativeReleaseModel(JNIEnv *, jclass, jlong handle) {
    auto *h = reinterpret_cast<LlamaCtx *>(handle);
    if (!h) return;
    if (h->ctx) llama_free(h->ctx);
    if (h->model) llama_model_free(h->model);
    delete h;
}

JNIEXPORT jstring JNICALL
Java_com_requiem_gametr_XcLlamaJni_nativeGetSystemInfo(JNIEnv *env, jclass) {
    return env->NewStringUTF(llama_print_system_info());
}

} // extern "C"

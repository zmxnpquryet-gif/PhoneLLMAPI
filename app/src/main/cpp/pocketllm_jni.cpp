// PocketLLM JNI bridge for llama.cpp 1.2.0-dev / ggml 1.3.0.
//
// This file is deliberately self-contained: it talks to the public llama.h / ggml-backend.h
// C API only and never touches llama.cpp's internal headers. All prompt templating, model
// discovery and HTTP/orchestration logic lives in Kotlin, so llama.cpp can stay at its
// upstream master branch unmodified.

#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif

#include <jni.h>
#include <android/log.h>
#include <android/api-level.h>
#include <dlfcn.h>
#include <sched.h>

#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <memory>
#include <mutex>
#include <unordered_map>
#include <string>
#include <unordered_set>
#include <vector>

#include "ggml-backend.h"
#include "ggml.h"
#include "llama.h"

// JNI symbol prefix. Keep this in sync with the Kotlin package of NativeLlamaBridge.
#define JNI_FN(name) Java_com_pocketllm_api_jni_NativeLlamaBridge_##name

namespace {

constexpr const char* kLogTag = "PocketLLM/llama";

// ---------------------------------------------------------------------------
// Logging
// ---------------------------------------------------------------------------

void androidLogCallback(enum ggml_log_level level, const char* text, void* /*user_data*/) {
    if (text == nullptr) {
        return;
    }
    int priority;
    switch (level) {
        case GGML_LOG_LEVEL_NONE:
            return;
        case GGML_LOG_LEVEL_DEBUG:
            priority = ANDROID_LOG_DEBUG;
            break;
        case GGML_LOG_LEVEL_INFO:
            priority = ANDROID_LOG_INFO;
            break;
        case GGML_LOG_LEVEL_WARN:
            priority = ANDROID_LOG_WARN;
            break;
        case GGML_LOG_LEVEL_ERROR:
            priority = ANDROID_LOG_ERROR;
            break;
        case GGML_LOG_LEVEL_CONT:
            priority = ANDROID_LOG_DEBUG;
            break;
        default:
            priority = ANDROID_LOG_VERBOSE;
            break;
    }
    size_t len = std::strlen(text);
    while (len > 0 && (text[len - 1] == '\n' || text[len - 1] == '\r')) {
        --len;
    }
    if (len == 0) {
        return;
    }
    // Never pass llama.cpp text as a format string.
    __android_log_print(priority, kLogTag, "%.*s", static_cast<int>(len), text);
}

void installLogCallback() {
    static std::once_flag once;
    std::call_once(once, []() { llama_log_set(&androidLogCallback, nullptr); });
}

// ---------------------------------------------------------------------------
// Strings (UTF-16 <-> UTF-8), arrays, time
// ---------------------------------------------------------------------------

void appendUtf8CodePoint(std::string& out, uint32_t cp) {
    if (cp <= 0x7Fu) {
        out.push_back(static_cast<char>(cp));
    } else if (cp <= 0x7FFu) {
        out.push_back(static_cast<char>(0xC0u | (cp >> 6)));
        out.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
    } else if (cp <= 0xFFFFu) {
        out.push_back(static_cast<char>(0xE0u | (cp >> 12)));
        out.push_back(static_cast<char>(0x80u | ((cp >> 6) & 0x3Fu)));
        out.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
    } else {
        out.push_back(static_cast<char>(0xF0u | (cp >> 18)));
        out.push_back(static_cast<char>(0x80u | ((cp >> 12) & 0x3Fu)));
        out.push_back(static_cast<char>(0x80u | ((cp >> 6) & 0x3Fu)));
        out.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
    }
}

// Converts a Java String (UTF-16) to standard UTF-8. Using GetStringChars instead of
// GetStringUTFChars avoids modified-UTF-8 surprises for CJK / emoji prompts.
std::string jstringToUtf8(JNIEnv* env, jstring value) {
    if (value == nullptr) {
        return {};
    }
    const jsize len = env->GetStringLength(value);
    if (len <= 0) {
        return {};
    }
    const jchar* chars = env->GetStringChars(value, nullptr);
    if (chars == nullptr) {
        return {};
    }
    std::string out;
    out.reserve(static_cast<size_t>(len));
    for (jsize i = 0; i < len; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xD800u && cp <= 0xDBFFu && (i + 1) < len) {
            const uint32_t low = chars[i + 1];
            if (low >= 0xDC00u && low <= 0xDFFFu) {
                cp = 0x10000u + ((cp - 0xD800u) << 10) + (low - 0xDC00u);
                ++i;
            } else {
                cp = 0xFFFDu;
            }
        } else if (cp >= 0xD800u && cp <= 0xDFFFu) {
            cp = 0xFFFDu;
        }
        appendUtf8CodePoint(out, cp);
    }
    env->ReleaseStringChars(value, chars);
    return out;
}

jstring utf8ToJstring(JNIEnv* env, const std::string& value) {
    std::u16string utf16;
    utf16.reserve(value.size());
    size_t i = 0;
    const size_t n = value.size();
    while (i < n) {
        const unsigned char c = static_cast<unsigned char>(value[i]);
        uint32_t cp = 0xFFFDu;
        size_t len = 1;
        if (c < 0x80u) {
            cp = c;
        } else if ((c & 0xE0u) == 0xC0u && (i + 1) < n) {
            cp = (static_cast<uint32_t>(c & 0x1Fu) << 6) |
                 static_cast<uint32_t>(value[i + 1] & 0x3Fu);
            len = 2;
            if (cp < 0x80u) {
                cp = 0xFFFDu;
            }
        } else if ((c & 0xF0u) == 0xE0u && (i + 2) < n) {
            cp = (static_cast<uint32_t>(c & 0x0Fu) << 12) |
                 (static_cast<uint32_t>(value[i + 1] & 0x3Fu) << 6) |
                 static_cast<uint32_t>(value[i + 2] & 0x3Fu);
            len = 3;
            if (cp < 0x800u) {
                cp = 0xFFFDu;
            }
        } else if ((c & 0xF8u) == 0xF0u && (i + 3) < n) {
            cp = (static_cast<uint32_t>(c & 0x07u) << 18) |
                 (static_cast<uint32_t>(value[i + 1] & 0x3Fu) << 12) |
                 (static_cast<uint32_t>(value[i + 2] & 0x3Fu) << 6) |
                 static_cast<uint32_t>(value[i + 3] & 0x3Fu);
            len = 4;
            if (cp < 0x10000u || cp > 0x10FFFFu) {
                cp = 0xFFFDu;
            }
        }
        i += len;
        if (cp >= 0x10000u) {
            cp -= 0x10000u;
            utf16.push_back(static_cast<char16_t>(0xD800u + (cp >> 10)));
            utf16.push_back(static_cast<char16_t>(0xDC00u + (cp & 0x3FFu)));
        } else {
            utf16.push_back(static_cast<char16_t>(cp));
        }
    }
    return env->NewString(reinterpret_cast<const jchar*>(utf16.data()),
                          static_cast<jsize>(utf16.size()));
}

jfloatArray emptyFloatArray(JNIEnv* env) {
    // Never call into the JVM while an exception is pending; returning null lets the pending
    // OutOfMemoryError / RuntimeException propagate to the Kotlin caller.
    if (env->ExceptionCheck()) {
        return nullptr;
    }
    return env->NewFloatArray(0);
}

std::vector<std::string> jstringArrayToUtf8(JNIEnv* env, jobjectArray array) {
    std::vector<std::string> out;
    if (array == nullptr) {
        return out;
    }
    const jsize n = env->GetArrayLength(array);
    if (n < 0 || env->ExceptionCheck()) {
        return out;
    }
    out.reserve(static_cast<size_t>(n));
    for (jsize i = 0; i < n; ++i) {
        jstring element = static_cast<jstring>(env->GetObjectArrayElement(array, i));
        out.push_back(jstringToUtf8(env, element));
        if (element != nullptr) {
            env->DeleteLocalRef(element);
        }
        if (env->ExceptionCheck()) {
            break;
        }
    }
    return out;
}

bool readByteArray(JNIEnv* env, jbyteArray array, std::string& out) {
    out.clear();
    if (array == nullptr) {
        return true;
    }
    const jsize n = env->GetArrayLength(array);
    if (n < 0 || env->ExceptionCheck()) {
        return false;
    }
    out.resize(static_cast<size_t>(n));
    if (n > 0) {
        env->GetByteArrayRegion(array, 0, n, reinterpret_cast<jbyte*>(out.data()));
        if (env->ExceptionCheck()) {
            out.clear();
            return false;
        }
    }
    return true;
}

int64_t nowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

// ---------------------------------------------------------------------------
// Session
// ---------------------------------------------------------------------------

struct LlamaSession {
    llama_model* model = nullptr;
    llama_context* ctx = nullptr;
    llama_batch_ext* batch = nullptr;
    const llama_vocab* vocab = nullptr;

    // Every token that is currently materialized in the KV cache (prompt + generated),
    // used for longest-common-prefix reuse on the next request.
    std::vector<llama_token> cached_tokens;

    // Set by nativeCancel from any thread; polled by the decode loop and by the ggml
    // abort callback during long prompt evaluation.
    std::atomic<bool> cancel_flag{false};

    // Desired runtime tuning parameters. They are written by nativeUpdateThreads() (possibly
    // from the UI / a thermal manager thread while a generation is in flight) and read by the
    // generation thread, which is the only thread that calls llama_set_n_threads() /
    // sched_setaffinity(). Keeping them atomic avoids any data race with llama_context.
    std::atomic<uint64_t> big_core_mask{0};
    std::atomic<int32_t> decode_threads{1};
    std::atomic<int32_t> prefill_threads{1};

    bool embeddings_enabled = false;
    // Normalized dimensions, pooling, offload, abort callback and last working FA/KV stage.
    llama_context_params params = llama_context_default_params();
    std::atomic_flag in_use = ATOMIC_FLAG_INIT;
    std::atomic<bool> context_ready{false};
    int32_t n_ctx = 0;
    uint32_t n_batch = 0;
    uint32_t n_ubatch = 0;
    int32_t effective_gpu_layers = 0;

    void clearKvCache() {
        llama_synchronize(ctx);
        if (auto mem = llama_get_memory(ctx)) llama_memory_clear(mem, true);
        cached_tokens.clear();
    }

    bool ensureInferenceContext();
    void releaseInferenceContext();
    ~LlamaSession() {
        releaseInferenceContext();
        if (model) llama_model_free(model);
    }
};

bool abortCallback(void* data) {
    auto* session = static_cast<LlamaSession*>(data);
    return session != nullptr && session->cancel_flag.load(std::memory_order_acquire);
}

// Opaque IDs cannot alias a later allocation at the same address. Each JNI call pins the
// session until it returns, including cancellation and thermal updates racing an unload.
std::mutex sessions_mutex;
std::unordered_map<jlong, std::shared_ptr<LlamaSession>> sessions;
jlong next_handle = 1;

std::shared_ptr<LlamaSession> lookupSession(jlong handle) {
    std::lock_guard<std::mutex> lock(sessions_mutex);
    auto it = sessions.find(handle);
    return it == sessions.end() ? nullptr : it->second;
}

// The engine serializes context operations. Reject overlapping/reentrant JNI calls defensively
// instead of blocking a token callback. Cancellation and tuning only access session atomics.
class ContextAccess {
    std::shared_ptr<LlamaSession> owner;
public:
    explicit ContextAccess(jlong handle) : owner(lookupSession(handle)) {
        if (owner && owner->in_use.test_and_set()) owner.reset();
    }
    ContextAccess(const ContextAccess&) = delete;
    ContextAccess& operator=(const ContextAccess&) = delete;
    ~ContextAccess() {
        if (owner) owner->in_use.clear();
    }
    LlamaSession* get() const { return owner.get(); }
};

void LlamaSession::releaseInferenceContext() {
    context_ready.store(false);
    if (ctx) llama_synchronize(ctx);
    if (batch) llama_batch_ext_free(batch);
    batch = nullptr;
    if (ctx) llama_free(ctx);
    ctx = nullptr;
    std::vector<llama_token>().swap(cached_tokens);
    cancel_flag.store(false);
}

bool LlamaSession::ensureInferenceContext() try {
    if (ctx) return true;
    cancel_flag.store(false);
    auto candidate = params;
    candidate.n_threads = decode_threads.load();
    candidate.n_threads_batch = prefill_threads.load();

    // Resume at the last successful stage. A quantized V cache can require flash attention.
    // ENABLED+KV -> AUTO+KV -> AUTO+F16 -> DISABLED+F16. With FA off, only vary KV.
    for (;;) {
        std::unique_ptr<llama_context, decltype(&llama_free)> next(
            llama_init_from_model(model, candidate), llama_free);
        if (next) {
            // llama_batch_ext_init uses throwing new. Publish neither object until both exist.
            batch = llama_batch_ext_init(next.get());
            if (!batch) return false;
            ctx = next.release();
            n_ctx = static_cast<int32_t>(llama_n_ctx(ctx));
            n_batch = llama_n_batch(ctx);
            n_ubatch = llama_n_ubatch(ctx);
            params = candidate;
            context_ready.store(true);
            return true;
        }
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "context init failed (flash_attn=%d, kv_type=%d)",
                            static_cast<int>(candidate.flash_attn_type), static_cast<int>(candidate.type_k));
        if (candidate.flash_attn_type == LLAMA_FLASH_ATTN_TYPE_ENABLED) {
            candidate.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
        } else if (candidate.type_k != GGML_TYPE_F16) {
            candidate.type_k = candidate.type_v = GGML_TYPE_F16;
        } else if (candidate.flash_attn_type == LLAMA_FLASH_ATTN_TYPE_AUTO) {
            candidate.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_DISABLED;
        } else {
            return false;
        }
    }
} catch (const std::exception& e) {
    __android_log_print(ANDROID_LOG_ERROR, kLogTag, "context or batch init: %s", e.what());
    return false;
}

// ---------------------------------------------------------------------------
// CPU affinity pinning
// ---------------------------------------------------------------------------

// Temporarily restricts the calling thread to the cores selected in `mask` and restores the
// previous affinity on destruction. Silently does nothing when pinning is disabled or refused by
// the kernel (some Android kernels / cpusets reject sched_setaffinity).
class ScopedCpuAffinity {
public:
    explicit ScopedCpuAffinity(uint64_t mask) {
        repin(mask);
    }

    // Applies a new mask (if it changed) on the calling thread. The original affinity captured
    // on first use is restored by the destructor.
    void repin(uint64_t mask) {
        if (mask == current_mask_) {
            return;
        }
        if (!original_captured_) {
            CPU_ZERO(&original_);
            if (sched_getaffinity(0, sizeof(original_), &original_) != 0) {
                return;
            }
            original_captured_ = true;
        } else if (active_) {
            sched_setaffinity(0, sizeof(original_), &original_);
            active_ = false;
        }
        current_mask_ = mask;
        if (mask == 0) {
            return;
        }
        cpu_set_t target;
        CPU_ZERO(&target);
        bool any = false;
        const int max_cpu = CPU_SETSIZE < 64 ? CPU_SETSIZE : 64;
        for (int cpu = 0; cpu < max_cpu; ++cpu) {
            if ((mask & (static_cast<uint64_t>(1) << cpu)) != 0 &&
                CPU_ISSET(cpu, &original_)) {
                CPU_SET(cpu, &target);
                any = true;
            }
        }
        if (!any) {
            return;
        }
        if (sched_setaffinity(0, sizeof(target), &target) == 0) {
            active_ = true;
        }
    }

    ~ScopedCpuAffinity() {
        if (active_) {
            sched_setaffinity(0, sizeof(original_), &original_);
        }
    }

    ScopedCpuAffinity(const ScopedCpuAffinity&) = delete;
    ScopedCpuAffinity& operator=(const ScopedCpuAffinity&) = delete;

private:
    cpu_set_t original_{};
    uint64_t current_mask_ = 0;
    bool original_captured_ = false;
    bool active_ = false;
};

// ---------------------------------------------------------------------------
// Tokenization / prompt helpers
// ---------------------------------------------------------------------------

bool tokenizeUtf8(const llama_vocab* vocab,
                  const std::string& text,
                  bool add_special,
                  bool parse_special,
                  std::vector<llama_token>& out) {
    out.clear();
    if (vocab == nullptr) {
        return false;
    }
    const int64_t text_len64 = static_cast<int64_t>(text.size());
    if (text_len64 > static_cast<int64_t>(std::numeric_limits<int32_t>::max())) {
        return false;
    }
    const int32_t text_len = static_cast<int32_t>(text_len64);

    size_t capacity = text.size() + 16;
    if (capacity < 16) {
        capacity = 16;
    }
    if (capacity > static_cast<size_t>(std::numeric_limits<int32_t>::max())) {
        capacity = static_cast<size_t>(std::numeric_limits<int32_t>::max());
    }
    out.resize(capacity);

    for (int attempt = 0; attempt < 4; ++attempt) {
        const int32_t n = llama_tokenize(vocab,
                                         text.data(),
                                         text_len,
                                         out.data(),
                                         static_cast<int32_t>(out.size()),
                                         add_special,
                                         parse_special);
        if (n == std::numeric_limits<int32_t>::min()) {
            // INT32_MIN: the tokenizer result exceeds the representable token count.
            return false;
        }
        if (n < 0) {
            const int64_t needed = -static_cast<int64_t>(n);
            if (needed <= 0 ||
                needed > static_cast<int64_t>(std::numeric_limits<int32_t>::max())) {
                return false;
            }
            out.resize(static_cast<size_t>(needed));
            continue;
        }
        out.resize(static_cast<size_t>(n));
        return true;
    }
    return false;
}

// Trims the oldest tokens so that the prompt plus `generation_reserve` fits in n_ctx. When the
// prompt starts with the model's BOS token, BOS is kept and the tokens right after it are dropped.
void trimPromptTokens(const llama_vocab* vocab,
                      std::vector<llama_token>& tokens,
                      int32_t n_ctx,
                      int32_t generation_reserve) {
    if (n_ctx <= 0 || tokens.empty()) {
        return;
    }
    int32_t reserve = std::max(0, generation_reserve);
    if (reserve >= n_ctx) {
        reserve = n_ctx - 1;
    }
    if (reserve < 0) {
        reserve = 0;
    }
    int32_t max_prompt = n_ctx - reserve;
    if (max_prompt < 1) {
        max_prompt = 1;
    }
    if (tokens.size() <= static_cast<size_t>(max_prompt)) {
        return;
    }
    const size_t excess = tokens.size() - static_cast<size_t>(max_prompt);
    const llama_token bos = vocab != nullptr ? llama_vocab_bos(vocab) : LLAMA_TOKEN_NULL;
    const bool keep_bos = bos != LLAMA_TOKEN_NULL && tokens.front() == bos;
    if (keep_bos && max_prompt >= 1) {
        tokens.erase(tokens.begin() + 1,
                     tokens.begin() + 1 + static_cast<std::ptrdiff_t>(excess));
    } else {
        tokens.erase(tokens.begin(),
                     tokens.begin() + static_cast<std::ptrdiff_t>(excess));
    }
}

void appendFallbackBos(const llama_vocab* vocab, std::vector<llama_token>& tokens) {
    if (!tokens.empty()) {
        return;
    }
    llama_token token = llama_vocab_bos(vocab);
    if (token == LLAMA_TOKEN_NULL) {
        token = llama_vocab_eos(vocab);
    }
    if (token == LLAMA_TOKEN_NULL) {
        token = 0;
    }
    tokens.push_back(token);
}

// Returns the length of the longest prefix of `buf` that ends on a complete UTF-8 code point.
// Any trailing incomplete multi-byte sequence is held back until the next token arrives.
size_t utf8CompletePrefixLength(const std::string& buf) {
    const size_t n = buf.size();
    size_t pos = 0;
    while (pos < n) {
        const unsigned char c = static_cast<unsigned char>(buf[pos]);
        size_t need;
        if (c < 0x80u) {
            need = 1;
        } else if ((c & 0xE0u) == 0xC0u) {
            need = 2;
        } else if ((c & 0xF0u) == 0xE0u) {
            need = 3;
        } else if ((c & 0xF8u) == 0xF0u) {
            need = 4;
        } else {
            // Invalid lead byte; pass it through as a single byte.
            ++pos;
            continue;
        }
        if (pos + need > n) {
            break; // incomplete sequence at the end: keep it buffered
        }
        bool valid = true;
        for (size_t k = 1; k < need; ++k) {
            if ((static_cast<unsigned char>(buf[pos + k]) & 0xC0u) != 0x80u) {
                valid = false;
                break;
            }
        }
        if (!valid) {
            ++pos;
            continue;
        }
        pos += need;
    }
    return pos;
}

bool tokenToPiece(const llama_vocab* vocab, llama_token token, std::string& out, bool special = false) {
    out.clear();
    char stack_buf[256];
    const int32_t n = llama_token_to_piece(vocab, token, stack_buf,
                                           static_cast<int32_t>(sizeof(stack_buf)), 0, special);
    if (n >= 0) {
        if (n > static_cast<int32_t>(sizeof(stack_buf))) {
            return false;
        }
        out.assign(stack_buf, static_cast<size_t>(n));
        return true;
    }
    if (n == std::numeric_limits<int32_t>::min()) {
        return false;
    }
    const size_t needed = static_cast<size_t>(-static_cast<int64_t>(n));
    if (needed == 0 || needed > (static_cast<size_t>(1) << 20)) {
        return false;
    }
    out.resize(needed);
    const int32_t written = llama_token_to_piece(vocab, token, out.data(),
                                                 static_cast<int32_t>(needed), 0, special);
    if (written < 0 || static_cast<size_t>(written) > needed) {
        out.clear();
        return false;
    }
    out.resize(static_cast<size_t>(written));
    return true;
}

// A complete JSON document grammar (GBNF). Mirrors llama.cpp's grammars/json.gbnf.
constexpr const char* kJsonGbnf = R"GBNF(root   ::= object
value  ::= object | array | string | number | ("true" | "false" | "null") ws

object ::=
  "{" ws (
            string ":" ws value
    ("," ws string ":" ws value)*
  )? "}" ws

array  ::=
  "[" ws (
            value
    ("," ws value)*
  )? "]" ws

string ::=
  "\"" (
    [^"\\\x7F\x00-\x1F] |
    "\\" (["\\bfnrt] | "u" [0-9a-fA-F]{4}) # escapes
  )* "\"" ws

number ::= ("-"? ([0-9] | [1-9] [0-9]{0,15})) ("." [0-9]+)? ([eE] [-+]? [0-9] [1-9]{0,15})? ws

# Optional space: by convention, applied in this grammar after literal chars when allowed
ws ::= | " " | "\n" [ \t]{0,20}
)GBNF";

ggml_type kvTypeFromCode(jint code) {
    switch (code) {
        case 1:
            return GGML_TYPE_Q8_0;
        case 2:
            return GGML_TYPE_Q4_0;
        case 0:
        default:
            return GGML_TYPE_F16;
    }
}

std::string g_last_backend_error;
std::mutex g_backend_error_mutex;

void setLastBackendError(const std::string& msg) {
    std::lock_guard<std::mutex> lock(g_backend_error_mutex);
    g_last_backend_error = msg;
}

std::string getLastBackendError() {
    std::lock_guard<std::mutex> lock(g_backend_error_mutex);
    return g_last_backend_error;
}

std::string buildBackendInfo() {
    const size_t count = ggml_backend_dev_count();
    if (count == 0) {
        const std::string last_err = getLastBackendError();
        if (!last_err.empty()) {
            return "No GGML backend devices loaded (" + last_err + ")";
        }
        return "No GGML backend devices loaded";
    }
    std::string out;
    for (size_t i = 0; i < count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (dev == nullptr) {
            continue;
        }
        const char* name = ggml_backend_dev_name(dev);
        const char* desc = ggml_backend_dev_description(dev);
        const std::string dev_name = (name != nullptr && name[0] != '\0') ? name : "backend";

        std::string features;
        ggml_backend_reg_t reg = ggml_backend_dev_backend_reg(dev);
        if (reg != nullptr) {
            auto get_features = reinterpret_cast<ggml_backend_get_features_t>(
                ggml_backend_reg_get_proc_address(reg, "ggml_backend_get_features"));
            if (get_features != nullptr) {
                ggml_backend_feature* feats = get_features(reg);
                if (feats != nullptr) {
                    for (size_t k = 0; feats[k].name != nullptr; ++k) {
                        if (!features.empty()) {
                            features += ", ";
                        }
                        features += feats[k].name;
                        if (feats[k].value != nullptr &&
                            std::strcmp(feats[k].value, "1") != 0) {
                            features += "=";
                            features += feats[k].value;
                        }
                    }
                }
            }
        }

        std::string detail = features;
        if (desc != nullptr && desc[0] != '\0' && std::strcmp(desc, dev_name.c_str()) != 0) {
            if (!detail.empty()) {
                detail += " | ";
            }
            detail += desc;
        }

        if (!out.empty()) {
            out += " | ";
        }
        out += dev_name;
        if (!detail.empty()) {
            out += " (";
            out += detail;
            out += ")";
        }
    }
    out += " [GGML_BACKEND_DL]";
    return out;
}

std::string findSelfLibraryDir() {
    Dl_info info{};
    if (dladdr(reinterpret_cast<const void*>(&findSelfLibraryDir), &info) == 0 ||
        info.dli_fname == nullptr || info.dli_fname[0] == '\0') {
        return {};
    }
    const std::string fname(info.dli_fname);
    const size_t slash = fname.find_last_of('/');
    if (slash == std::string::npos || slash == 0) {
        return {};
    }
    return fname.substr(0, slash);
}

// Probes compiled GGML CPU backend variants directly via dlopen/ggml_backend_score.
// This is essential on Android when packaging uses extractNativeLibs="false"
// (useLegacyPackaging = false for 16 KB zero-copy ELF alignment): nativeLibraryDir is
// empty on disk so ggml_backend_load_all_from_path() finds 0 files, whereas Android's
// Bionic linker resolves bare sonames straight out of base.apk!/lib/<abi>/.
bool loadBestAndroidCpuBackend(const std::string& lib_dir) {
#if defined(__aarch64__) || defined(_M_ARM64)
    static constexpr const char* kCpuCandidates[] = {
        "libggml-cpu-android_armv9.2_2.so",
        "libggml-cpu-android_armv9.2_1.so",
        "libggml-cpu-android_armv9.0_1.so",
        "libggml-cpu-android_armv8.6_1.so",
        "libggml-cpu-android_armv8.2_2.so",
        "libggml-cpu-android_armv8.2_1.so",
        "libggml-cpu-android_armv8.0_1.so",
        "libggml-cpu.so",
    };
#elif defined(__x86_64__) || defined(_M_X64)
    static constexpr const char* kCpuCandidates[] = {
        "libggml-cpu-sapphirerapids.so",
        "libggml-cpu-alderlake.so",
        "libggml-cpu-zen4.so",
        "libggml-cpu-cooperlake.so",
        "libggml-cpu-icelake.so",
        "libggml-cpu-cascadelake.so",
        "libggml-cpu-cannonlake.so",
        "libggml-cpu-skylakex.so",
        "libggml-cpu-haswell.so",
        "libggml-cpu-piledriver.so",
        "libggml-cpu-ivybridge.so",
        "libggml-cpu-sandybridge.so",
        "libggml-cpu-sse42.so",
        "libggml-cpu-x64.so",
        "libggml-cpu.so",
    };
#else
    static constexpr const char* kCpuCandidates[] = {
        "libggml-cpu.so",
    };
#endif

    // Build deduplicated probe prefixes: bare soname (Bionic classloader-namespace),
    // self library directory (e.g. .../base.apk!/lib/arm64-v8a), and nativeLibraryDir.
    std::vector<std::string> prefixes;
    prefixes.emplace_back("");
    const std::string self_dir = findSelfLibraryDir();
    if (!self_dir.empty()) {
        prefixes.push_back(self_dir);
    }
    if (!lib_dir.empty() && lib_dir != self_dir) {
        prefixes.push_back(lib_dir);
    }

    using ScoreFn = int (*)();
    int best_score = 0;
    std::string best_path;
    std::string last_dl_error;

    for (const char* name : kCpuCandidates) {
        std::string load_path;
        void* handle = nullptr;
        for (const std::string& prefix : prefixes) {
            load_path = prefix.empty() ? std::string(name) : (prefix + "/" + name);
            dlerror(); // clear stale error
            handle = dlopen(load_path.c_str(), RTLD_NOW | RTLD_LOCAL);
            if (handle != nullptr) {
                break;
            }
            const char* err = dlerror();
            if (err != nullptr && err[0] != '\0') {
                last_dl_error = err;
            }
        }
        if (handle == nullptr) {
            continue;
        }
        auto score_fn = reinterpret_cast<ScoreFn>(dlsym(handle, "ggml_backend_score"));
        const int score = (score_fn != nullptr) ? score_fn() : 1;
        __android_log_print(ANDROID_LOG_DEBUG, kLogTag,
                            "loadBestAndroidCpuBackend: probed %s -> score=%d",
                            load_path.c_str(), score);
        dlclose(handle);
        if (score > best_score) {
            best_score = score;
            best_path = load_path;
        }
    }

    if (!best_path.empty()) {
        ggml_backend_reg_t reg = ggml_backend_load(best_path.c_str());
        if (reg != nullptr && ggml_backend_dev_count() > 0) {
            setLastBackendError("");
            __android_log_print(ANDROID_LOG_INFO, kLogTag,
                                "loadBestAndroidCpuBackend: loaded %s (score=%d)",
                                best_path.c_str(), best_score);
            return true;
        }
    }

    // Defensive fallback: try ggml_backend_load directly in descending ISA order.
    for (const char* name : kCpuCandidates) {
        for (const std::string& prefix : prefixes) {
            const std::string candidate =
                prefix.empty() ? std::string(name) : (prefix + "/" + name);
            if (ggml_backend_load(candidate.c_str()) != nullptr &&
                ggml_backend_dev_count() > 0) {
                setLastBackendError("");
                __android_log_print(ANDROID_LOG_INFO, kLogTag,
                                    "loadBestAndroidCpuBackend: fallback loaded %s",
                                    candidate.c_str());
                return true;
            }
        }
    }
    if (!last_dl_error.empty()) {
        setLastBackendError(last_dl_error);
    }
    return false;
}

bool hasGpuDevice() {
    const size_t count = ggml_backend_dev_count();
    for (size_t i = 0; i < count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (dev == nullptr) {
            continue;
        }
        const enum ggml_backend_dev_type type = ggml_backend_dev_type(dev);
        if (type == GGML_BACKEND_DEVICE_TYPE_GPU || type == GGML_BACKEND_DEVICE_TYPE_IGPU) {
            return true;
        }
    }
    return false;
}

bool deviceSupportsVulkan11() {
    return android_get_device_api_level() >= 29;
}

// Probes the dynamically loaded Vulkan backend by soname/path. Returns true when at least
// one GPU device is registered. On devices without Vulkan this simply costs one dlopen.
bool ensureGpuBackendLoaded(const std::string& lib_dir) {
    if (!deviceSupportsVulkan11()) {
        __android_log_print(ANDROID_LOG_INFO, kLogTag,
                            "ensureGpuBackendLoaded: API level < 29, Vulkan GPU disabled");
        return false;
    }
    if (hasGpuDevice()) {
        return true;
    }
    static std::mutex gpu_mutex;
    std::lock_guard<std::mutex> lock(gpu_mutex);
    if (hasGpuDevice()) {
        return true;
    }

    static constexpr const char* kGpuCandidates[] = {
        "libggml-vulkan.so",
    };
    std::vector<std::string> prefixes;
    prefixes.emplace_back("");
    const std::string self_dir = findSelfLibraryDir();
    if (!self_dir.empty()) {
        prefixes.push_back(self_dir);
    }
    if (!lib_dir.empty() && lib_dir != self_dir) {
        prefixes.push_back(lib_dir);
    }

    for (const char* name : kGpuCandidates) {
        for (const std::string& prefix : prefixes) {
            const std::string path = prefix.empty() ? std::string(name) : (prefix + "/" + name);
            dlerror();
            void* handle = dlopen(path.c_str(), RTLD_NOW | RTLD_LOCAL);
            if (handle == nullptr) {
                continue;
            }
            dlclose(handle);
            ggml_backend_reg_t reg = ggml_backend_load(path.c_str());
            if (reg != nullptr && hasGpuDevice()) {
                __android_log_print(ANDROID_LOG_INFO, kLogTag,
                                    "ensureGpuBackendLoaded: loaded %s", path.c_str());
                return true;
            }
        }
    }
    __android_log_print(ANDROID_LOG_INFO, kLogTag,
                        "ensureGpuBackendLoaded: no Vulkan backend available");
    return false;
}

void ensureGgmlBackendsLoaded(const std::string& lib_dir) {
    static std::mutex init_mutex;
    static std::once_flag backend_once;
    std::lock_guard<std::mutex> lock(init_mutex);
    if (ggml_backend_dev_count() == 0) {
        if (!lib_dir.empty()) {
            ggml_backend_load_all_from_path(lib_dir.c_str());
        } else {
            ggml_backend_load_all();
        }
    }
    if (ggml_backend_dev_count() == 0) {
        loadBestAndroidCpuBackend(lib_dir);
    }
    std::call_once(backend_once, []() { llama_backend_init(); });
}

std::string tokenToSpecialPiece(const llama_vocab* vocab, llama_token token) {
    if (vocab == nullptr || token == LLAMA_TOKEN_NULL) {
        return {};
    }
    char buf[128] = {};
    const int32_t n = llama_token_to_piece(vocab, token, buf, static_cast<int32_t>(sizeof(buf)), 0, true);
    if (n > 0 && n <= static_cast<int32_t>(sizeof(buf))) {
        return std::string(buf, static_cast<size_t>(n));
    }
    return {};
}

std::string readModelDecisionType(const llama_model* model) {
    if (model == nullptr) return {};
    char arch_buf[128] = {};
    if (llama_model_meta_val_str(model, "general.architecture", arch_buf, sizeof(arch_buf)) < 0) {
        return {};
    }
    arch_buf[sizeof(arch_buf) - 1] = '\0';
    const std::string key = std::string(arch_buf) + ".decision.type";
    char type_buf[128] = {};
    if (llama_model_meta_val_str(model, key.c_str(), type_buf, sizeof(type_buf)) < 0) {
        return {};
    }
    type_buf[sizeof(type_buf) - 1] = '\0';
    return std::string(type_buf);
}

std::array<std::string, 20> collectModelMetadata(LlamaSession* session) {
    std::array<std::string, 20> fields{};
    if (session == nullptr || session->model == nullptr) {
        return fields;
    }
    const llama_model* model = session->model;
    const llama_vocab* vocab = session->vocab != nullptr ? session->vocab
                                                         : llama_model_get_vocab(model);

    fields[0] = std::to_string(vocab != nullptr ? llama_vocab_n_tokens(vocab) : 0);
    fields[1] = std::to_string(llama_model_n_ctx_train(model));
    fields[2] = std::to_string(llama_model_n_embd(model));
    fields[3] = std::to_string(llama_model_n_layer(model));
    fields[4] = std::to_string(static_cast<unsigned long long>(llama_model_n_params(model)));
    fields[5] = std::to_string(static_cast<unsigned long long>(llama_model_size(model)));

    char arch_buf[256] = {};
    char desc_buf[1024] = {};

    const char* tmpl = llama_model_chat_template(model, nullptr);
    fields[6] = tmpl != nullptr ? tmpl : "";

    if (llama_model_meta_val_str(model, "general.architecture", arch_buf, sizeof(arch_buf)) >= 0) {
        arch_buf[sizeof(arch_buf) - 1] = '\0';
        fields[7] = arch_buf;
    }
    if (llama_model_desc(model, desc_buf, sizeof(desc_buf)) > 0) {
        desc_buf[sizeof(desc_buf) - 1] = '\0';
        fields[8] = desc_buf;
    }

    const std::string arch = fields[7];
    const std::string decision_type = readModelDecisionType(model);
    fields[9] = decision_type;
    if (!arch.empty()) {
        char val_buf[128] = {};
        const std::string head_key = arch + ".decision.max_head_tokens";
        if (llama_model_meta_val_str(model, head_key.c_str(), val_buf, sizeof(val_buf)) >= 0) {
            val_buf[sizeof(val_buf) - 1] = '\0';
            fields[10] = val_buf;
        }
        const std::string temp_prefix = arch + ".decision.temperature.";
        std::string temps;
        const int32_t meta_count = llama_model_meta_count(model);
        for (int32_t i = 0; i < meta_count; ++i) {
            char key_buf[256] = {};
            char tval_buf[64] = {};
            if (llama_model_meta_key_by_index(model, i, key_buf, sizeof(key_buf)) < 0) {
                continue;
            }
            key_buf[sizeof(key_buf) - 1] = '\0';
            const std::string k(key_buf);
            if (k.size() <= temp_prefix.size() || k.compare(0, temp_prefix.size(), temp_prefix) != 0) {
                continue;
            }
            if (llama_model_meta_val_str_by_index(model, i, tval_buf, sizeof(tval_buf)) < 0) {
                continue;
            }
            tval_buf[sizeof(tval_buf) - 1] = '\0';
            if (!temps.empty()) temps.push_back(';');
            temps.append(k.substr(temp_prefix.size()));
            temps.push_back('=');
            temps.append(tval_buf);
        }
        fields[11] = temps;
    }
    if (vocab != nullptr) {
        fields[12] = tokenToSpecialPiece(vocab, llama_vocab_bos(vocab));
        const llama_token sep_tok = llama_vocab_sep(vocab);
        fields[13] = tokenToSpecialPiece(vocab, sep_tok != LLAMA_TOKEN_NULL ? sep_tok : llama_vocab_eos(vocab));
        fields[14] = tokenToSpecialPiece(vocab, llama_vocab_mask(vocab));
    }
    fields[15] = std::to_string(session->effective_gpu_layers);
    // First-layer geometry is an estimate for heterogeneous attention architectures.
    if (llama_model_n_layer(model) > 0) {
        fields[16] = std::to_string(llama_model_n_head(model));
        fields[17] = std::to_string(llama_model_n_head_kv(model));
    }
    fields[18] = std::to_string(session->n_ctx);
    fields[19] = ggml_type_name(session->params.type_k);
    return fields;
}

} // namespace

// ===========================================================================
// JNI entry points
// ===========================================================================

extern "C" {

JNIEXPORT jboolean JNICALL JNI_FN(nativeInitBackend)(JNIEnv* env, jobject /*thiz*/,
                                                     jstring nativeLibDir) {
    installLogCallback();

    const std::string lib_dir = jstringToUtf8(env, nativeLibDir);
    ensureGgmlBackendsLoaded(lib_dir);
    ensureGpuBackendLoaded(lib_dir);

    const size_t devices = ggml_backend_dev_count();
    if (devices == 0) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                            "nativeInitBackend: no ggml backend devices loaded (nativeLibDir=%s)",
                            lib_dir.empty() ? "<empty>" : lib_dir.c_str());
        return JNI_FALSE;
    } else {
        __android_log_print(ANDROID_LOG_INFO, kLogTag,
                            "nativeInitBackend: %zu backend device(s) loaded (%s)",
                            devices, buildBackendInfo().c_str());
    }
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL JNI_FN(nativeGetBackendInfo)(JNIEnv* env, jobject /*thiz*/) {
    return utf8ToJstring(env, buildBackendInfo());
}

JNIEXPORT jlong JNICALL JNI_FN(nativeLoadModel)(
    JNIEnv* env, jobject /*thiz*/, jstring path, jint n_ctx, jint n_batch, jint n_ubatch,
    jint decode_threads, jint prefill_threads, jint kv_cache_type, jboolean flash_attn,
    jboolean use_mmap, jlong big_core_mask, jboolean embeddings_enabled, jint gpu_layers) try {
    if (path == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "nativeLoadModel: null path");
        return 0;
    }
    const std::string model_path = jstringToUtf8(env, path);
    if (model_path.empty()) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "nativeLoadModel: empty path");
        return 0;
    }

    installLogCallback();
    ensureGgmlBackendsLoaded("");
    if (gpu_layers != 0) {
        ensureGpuBackendLoaded("");
    }

    llama_model_params model_params = llama_model_default_params();
    model_params.load_mode = use_mmap ? LLAMA_LOAD_MODE_AUTO : LLAMA_LOAD_MODE_NONE;
    model_params.split_mode = LLAMA_SPLIT_MODE_NONE;
    const bool gpu_available = gpu_layers != 0 && deviceSupportsVulkan11() && hasGpuDevice();
    const int32_t effective_gpu_layers = gpu_available ? gpu_layers : 0;
    model_params.n_gpu_layers = effective_gpu_layers;
    model_params.use_extra_bufts = true; // enables runtime weight repacking when available

    const int64_t load_start = nowNs();
    auto session = std::make_shared<LlamaSession>();
    llama_model* model = llama_model_load_from_file(model_path.c_str(), model_params);
    if (model == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                            "nativeLoadModel: failed to load model %s", model_path.c_str());
        return 0;
    }

    session->model = model;
    session->vocab = llama_model_get_vocab(model);
    session->big_core_mask.store(static_cast<uint64_t>(big_core_mask),
                                 std::memory_order_release);
    session->effective_gpu_layers = effective_gpu_layers;
    session->embeddings_enabled = embeddings_enabled == JNI_TRUE;
    session->cancel_flag.store(false, std::memory_order_release);

    // Encoder/marker System One decision models (e.g. Laya, Julia-1, Kev) read per-token
    // embeddings with LLAMA_POOLING_TYPE_NONE. Enable that automatically from GGUF metadata.
    const std::string decision_type = readModelDecisionType(model);
    const bool is_marker_decision =
        decision_type == "laya" || decision_type == "kev" || decision_type == "lfm2-d1-omni";
    if (is_marker_decision) {
        session->embeddings_enabled = true;
    }

    const ggml_type requested_kv = kvTypeFromCode(kv_cache_type);
    const bool wants_flash = flash_attn == JNI_TRUE;

    int32_t req_ctx = n_ctx > 0 ? n_ctx : 0;
    int32_t req_batch = n_batch > 0 ? n_batch : 512;
    int32_t req_ubatch = n_ubatch > 0 ? n_ubatch : std::min<int32_t>(req_batch, 256);
    if (req_ubatch > req_batch) {
        req_ubatch = req_batch;
    }
    if (req_ctx > 0) {
        if (req_batch > req_ctx) {
            req_batch = req_ctx;
        }
        if (req_ubatch > req_ctx) {
            req_ubatch = req_ctx;
        }
    }
    if (is_marker_decision) {
        const int32_t target_batch = req_ctx > 0 ? std::min<int32_t>(req_ctx, 2048) : 2048;
        if (req_batch < target_batch) {
            req_batch = target_batch;
        }
        req_ubatch = req_batch;
    }
    if (req_batch < 1) {
        req_batch = 1;
    }
    if (req_ubatch < 1) {
        req_ubatch = 1;
    }
    const int32_t req_decode_threads = decode_threads > 0 ? decode_threads : 4;
    const int32_t req_prefill_threads = prefill_threads > 0 ? prefill_threads : 6;
    session->decode_threads.store(req_decode_threads, std::memory_order_release);
    session->prefill_threads.store(req_prefill_threads, std::memory_order_release);

    auto& params = session->params;
    params.n_ctx = static_cast<uint32_t>(req_ctx);
    params.n_batch = static_cast<uint32_t>(req_batch);
    params.n_ubatch = static_cast<uint32_t>(req_ubatch);
    params.embeddings = session->embeddings_enabled;
    params.offload_kqv = effective_gpu_layers != 0;
    if (is_marker_decision) params.pooling_type = LLAMA_POOLING_TYPE_NONE;
    params.no_perf = true;
    params.flash_attn_type = wants_flash ? LLAMA_FLASH_ATTN_TYPE_ENABLED : LLAMA_FLASH_ATTN_TYPE_DISABLED;
    params.type_k = params.type_v = requested_kv;
    params.abort_callback = &abortCallback;
    params.abort_callback_data = session.get();
    if (!session->ensureInferenceContext()) return 0;

    const int64_t load_end = nowNs();
    __android_log_print(
        ANDROID_LOG_INFO, kLogTag,
        "nativeLoadModel: loaded %s in %.1f ms (n_ctx=%d, n_batch=%u, n_ubatch=%u, "
        "n_threads=%d/%d, kv_type=%d, flash_attn=%d, mmap=%d, gpu_layers=%d)",
        model_path.c_str(), static_cast<double>(load_end - load_start) / 1.0e6,
        session->n_ctx, session->n_batch, session->n_ubatch, req_decode_threads,
        req_prefill_threads, static_cast<int>(params.type_k), static_cast<int>(params.flash_attn_type),
        use_mmap == JNI_TRUE ? 1 : 0, static_cast<int>(effective_gpu_layers));

    std::lock_guard<std::mutex> lock(sessions_mutex);
    const jlong handle = next_handle++;
    sessions.emplace(handle, session);
    return handle;
} catch (const std::exception& e) {
    __android_log_print(ANDROID_LOG_ERROR, kLogTag, "model init: %s", e.what());
    return 0;
}

JNIEXPORT void JNICALL JNI_FN(nativeUnloadModel)(JNIEnv*, jobject, jlong handle) {
    std::shared_ptr<LlamaSession> session;
    {
        std::lock_guard<std::mutex> lock(sessions_mutex);
        auto it = sessions.find(handle);
        if (it == sessions.end()) return;
        session = std::move(it->second);
        sessions.erase(it);
    }
    // Destruction happens outside the registry lock, after the last outstanding call returns.
    session->cancel_flag.store(true);
}

JNIEXPORT jboolean JNICALL JNI_FN(nativeReleaseInferenceContext)(JNIEnv*, jobject, jlong handle) {
    ContextAccess access(handle);
    if (!access.get()) return JNI_FALSE;
    access.get()->releaseInferenceContext();
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL JNI_FN(nativeEnsureInferenceContext)(JNIEnv*, jobject, jlong handle) {
    ContextAccess access(handle);
    return access.get() && access.get()->ensureInferenceContext();
}

JNIEXPORT jboolean JNICALL JNI_FN(nativeIsContextReady)(JNIEnv*, jobject, jlong handle) {
    auto session = lookupSession(handle);
    return session && session->context_ready.load();
}

JNIEXPORT jobjectArray JNICALL JNI_FN(nativeGetModelMetadata)(JNIEnv* env, jobject /*thiz*/,
                                                              jlong handle) {
    ContextAccess access(handle);
    const auto fields = collectModelMetadata(access.get());
    jclass string_class = env->FindClass("java/lang/String");
    if (string_class == nullptr) {
        return nullptr;
    }
    jobjectArray result =
        env->NewObjectArray(static_cast<jsize>(fields.size()), string_class, nullptr);
    env->DeleteLocalRef(string_class);
    if (result == nullptr) {
        return nullptr;
    }
    for (size_t i = 0; i < fields.size(); ++i) {
        jstring value = utf8ToJstring(env, fields[i]);
        if (value == nullptr) {
            return nullptr; // OutOfMemoryError is pending
        }
        env->SetObjectArrayElement(result, static_cast<jsize>(i), value);
        env->DeleteLocalRef(value);
        if (env->ExceptionCheck()) {
            return nullptr;
        }
    }
    return result;
}

JNIEXPORT void JNICALL JNI_FN(nativeUpdateThreads)(JNIEnv* /*env*/, jobject /*thiz*/,
                                                   jlong handle, jint decode_threads,
                                                   jint prefill_threads, jlong big_core_mask) {
    auto session = lookupSession(handle);
    if (session == nullptr) {
        return;
    }
    // Do not call llama_set_n_threads() here: this function can be invoked from another thread
    // (e.g. thermal scaling) while a generation is decoding. Store the desired values
    // atomically; the generation thread applies them at the next batch boundary.
    const int32_t decode = decode_threads > 0 ? decode_threads : 1;
    const int32_t prefill = prefill_threads > 0 ? prefill_threads : decode;
    session->decode_threads.store(decode, std::memory_order_release);
    session->prefill_threads.store(prefill, std::memory_order_release);
    session->big_core_mask.store(static_cast<uint64_t>(big_core_mask),
                                 std::memory_order_release);
    __android_log_print(ANDROID_LOG_INFO, kLogTag,
                        "nativeUpdateThreads: decode=%d, prefill=%d, big_core_mask=0x%llx",
                        decode, prefill,
                        static_cast<unsigned long long>(
                            static_cast<uint64_t>(big_core_mask)));
}

JNIEXPORT void JNICALL JNI_FN(nativeClearKvCache)(JNIEnv* /*env*/, jobject /*thiz*/,
                                                  jlong handle) {
    ContextAccess access(handle);
    LlamaSession* session = access.get();
    if (session == nullptr || session->ctx == nullptr) {
        return;
    }
    session->clearKvCache();
    session->cancel_flag.store(false, std::memory_order_release);
}

JNIEXPORT jint JNICALL JNI_FN(nativeGetKvCacheTokenCount)(JNIEnv* /*env*/, jobject /*thiz*/,
                                                          jlong handle) {
    ContextAccess access(handle);
    LlamaSession* session = access.get();
    if (session == nullptr) {
        return 0;
    }
    const size_t count = session->cached_tokens.size();
    return static_cast<jint>(
        std::min<size_t>(count, static_cast<size_t>(std::numeric_limits<jint>::max())));
}

JNIEXPORT jstring JNICALL JNI_FN(nativeApplyChatTemplate)(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jobjectArray roles, jobjectArray contents,
    jboolean add_assistant) {
    auto session = lookupSession(handle);
    if (session == nullptr || session->model == nullptr) {
        return nullptr;
    }
    // Only the templates compiled into llama.cpp's templating code are supported here; any
    // modern Jinja template returns -1 below and Kotlin's PromptTemplateEngine takes over.
    const char* tmpl = llama_model_chat_template(session->model, nullptr);
    if (tmpl == nullptr || tmpl[0] == '\0') {
        return nullptr;
    }

    std::vector<std::string> role_strings = jstringArrayToUtf8(env, roles);
    std::vector<std::string> content_strings = jstringArrayToUtf8(env, contents);
    if (role_strings.size() != content_strings.size()) {
        return nullptr;
    }
    if (env->ExceptionCheck()) {
        return nullptr;
    }

    const size_t n_msg = role_strings.size();
    std::vector<llama_chat_message> messages(n_msg);
    for (size_t i = 0; i < n_msg; ++i) {
        messages[i].role = role_strings[i].c_str();
        messages[i].content = content_strings[i].c_str();
    }

    const int32_t required = llama_chat_apply_template(
        tmpl, messages.data(), n_msg, add_assistant == JNI_TRUE, nullptr, 0);
    if (required < 0) {
        return nullptr;
    }
    std::string rendered(static_cast<size_t>(required) + 1, '\0');
    int32_t written = llama_chat_apply_template(
        tmpl, messages.data(), n_msg, add_assistant == JNI_TRUE,
        rendered.data(), static_cast<int32_t>(rendered.size()));
    if (written < 0) {
        return nullptr;
    }
    if (written > required) {
        rendered.resize(static_cast<size_t>(written) + 1, '\0');
        written = llama_chat_apply_template(
            tmpl, messages.data(), n_msg, add_assistant == JNI_TRUE,
            rendered.data(), static_cast<int32_t>(rendered.size()));
        if (written < 0) {
            return nullptr;
        }
    }
    rendered.resize(static_cast<size_t>(written));
    return utf8ToJstring(env, rendered);
}

JNIEXPORT jlongArray JNICALL JNI_FN(nativeGenerateStream)(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jbyteArray prompt_utf8, jint max_tokens,
    jfloat temperature, jfloat top_p, jint top_k, jfloat min_p, jfloat repeat_penalty,
    jint repeat_last_n, jfloat presence_penalty, jfloat frequency_penalty, jint seed,
    jboolean json_mode, jint thinking_budget, jbyteArray think_start_utf8,
    jbyteArray think_end_utf8, jboolean starts_inside_thinking, jobject callback) {
    auto makeStats = [env](int64_t prompt_tokens, int64_t completion_tokens,
                           int64_t kv_reused, int64_t prompt_ns, int64_t eval_ns, bool eog,
                           bool cancelled) -> jlongArray {
        // A Kotlin callback may have thrown; do not issue further JNI calls while that
        // exception is pending - returning null lets the JVM rethrow it to the caller.
        if (env->ExceptionCheck()) {
            return nullptr;
        }
        jlongArray result = env->NewLongArray(7);
        if (result == nullptr) {
            return nullptr;
        }
        const jlong values[7] = {
            static_cast<jlong>(prompt_tokens),     static_cast<jlong>(completion_tokens),
            static_cast<jlong>(kv_reused),          static_cast<jlong>(prompt_ns),
            static_cast<jlong>(eval_ns),            static_cast<jlong>(eog ? 1 : 0),
            static_cast<jlong>(cancelled ? 1 : 0),
        };
        env->SetLongArrayRegion(result, 0, 7, values);
        return result;
    };

    ContextAccess access(handle);
    LlamaSession* session = access.get();
    if (session == nullptr || session->ctx == nullptr || session->model == nullptr ||
        session->vocab == nullptr || session->batch == nullptr) {
        return makeStats(0, 0, 0, 0, 0, false, true);
    }

    // A fresh request clears any cancellation requested for the previous one.
    session->cancel_flag.store(false, std::memory_order_release);

    const llama_vocab* vocab = session->vocab;
    llama_context* ctx = session->ctx;
    llama_batch_ext* batch = session->batch;

    // Desired thread counts are read from atomics so nativeUpdateThreads() may be called from
    // another thread at any time. llama_set_n_threads() is only ever invoked here, on the
    // generation thread, at batch boundaries (never concurrently with llama_process()).
    int32_t applied_decode_threads = -1;
    int32_t applied_prefill_threads = -1;
    auto syncThreads = [&]() {
        int32_t decode = session->decode_threads.load(std::memory_order_acquire);
        if (decode < 1) {
            decode = 1;
        }
        int32_t prefill = session->prefill_threads.load(std::memory_order_acquire);
        if (prefill < 1) {
            prefill = decode;
        }
        if (decode != applied_decode_threads || prefill != applied_prefill_threads) {
            llama_set_n_threads(ctx, decode, prefill);
            applied_decode_threads = decode;
            applied_prefill_threads = prefill;
        }
    };

    // Pin the current thread to the selected (big) cores for the duration of the request.
    // Re-applied at batch boundaries if nativeUpdateThreads() changes the mask mid-generation.
    ScopedCpuAffinity affinity(session->big_core_mask.load(std::memory_order_acquire));

    // Locate NativeTokenCallback.onToken(byte[]): Boolean.
    jmethodID on_token = nullptr;
    if (callback != nullptr) {
        jclass callback_class = env->GetObjectClass(callback);
        if (callback_class != nullptr) {
            on_token = env->GetMethodID(callback_class, "onToken", "([B)Z");
            if (on_token == nullptr && env->ExceptionCheck()) {
                env->ExceptionClear();
            }
            if (on_token == nullptr) {
                // Fall back to the interface declaration (works even if the runtime class is a
                // synthetic lambda whose method is inherited from the fun interface).
                jclass iface =
                    env->FindClass("com/pocketllm/api/engine/NativeTokenCallback");
                if (iface != nullptr) {
                    on_token = env->GetMethodID(iface, "onToken", "([B)Z");
                    env->DeleteLocalRef(iface);
                }
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                }
            }
            env->DeleteLocalRef(callback_class);
        } else if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
    }
    if (on_token == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                            "nativeGenerateStream: callback has no onToken([B)Z method");
        return makeStats(0, 0, 0, 0, 0, false, true);
    }

    std::string prompt;
    if (!readByteArray(env, prompt_utf8, prompt)) {
        return makeStats(0, 0, 0, 0, 0, false, true);
    }

    // ---------------- tokenize + context trimming ----------------
    std::vector<llama_token> prompt_tokens;
    if (!tokenizeUtf8(vocab, prompt, true, true, prompt_tokens)) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                            "nativeGenerateStream: tokenization failed");
        return makeStats(0, 0, 0, 0, 0, false, true);
    }
    appendFallbackBos(vocab, prompt_tokens);

    const int32_t n_ctx =
        session->n_ctx > 0 ? session->n_ctx : static_cast<int32_t>(llama_n_ctx(ctx));
    int32_t n_batch =
        session->n_batch > 0 ? static_cast<int32_t>(session->n_batch)
                             : static_cast<int32_t>(llama_n_batch(ctx));
    if (n_batch < 1) {
        n_batch = 1;
    }
    if (n_ctx < 1) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                            "nativeGenerateStream: invalid context size %d", n_ctx);
        return makeStats(static_cast<int64_t>(prompt_tokens.size()), 0, 0, 0, 0, false, true);
    }

    int32_t generation_reserve = 0;
    if (max_tokens > 0) {
        const int32_t quarter = std::max<int32_t>(1, n_ctx / 4);
        generation_reserve = std::min<int32_t>(max_tokens, quarter);
    }
    trimPromptTokens(vocab, prompt_tokens, n_ctx, generation_reserve);
    const int64_t prompt_token_count = static_cast<int64_t>(prompt_tokens.size());

    // ---------------- KV-cache prefix reuse ----------------
    std::vector<llama_token>& cached = session->cached_tokens;
    llama_memory_t mem = llama_get_memory(ctx);

    // The preceding call may have returned without reading its final logits.
    if (!cached.empty()) llama_synchronize(ctx);
    size_t common = 0;
    {
        const size_t max_common = std::min(cached.size(), prompt_tokens.size());
        while (common < max_common && cached[common] == prompt_tokens[common]) {
            ++common;
        }
        // Always evaluate at least one token so the logits reflect the current prompt and any
        // sampler/template changes.
        if (common == prompt_tokens.size() && common > 0) {
            --common;
        }
        if (common > 0 && mem != nullptr) {
            if (!llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(common), -1)) {
                // Partial removal is not supported (e.g. recurrent models): start clean.
                llama_memory_clear(mem, true);
                cached.clear();
                common = 0;
            } else {
                cached.resize(common);
            }
        } else {
            if (mem != nullptr && !cached.empty()) {
                llama_memory_clear(mem, true);
            }
            cached.clear();
            common = 0;
        }
    }
    const int64_t kv_reused = static_cast<int64_t>(common);

    bool cancelled = false;
    bool failed = false;
    bool stopped_by_eog = false;

    // ---------------- prompt evaluation (chunked by n_batch) ----------------
    const int64_t prompt_start_ns = nowNs();
    syncThreads();
    size_t offset = common;
    while (offset < prompt_tokens.size()) {
        if (session->cancel_flag.load(std::memory_order_acquire)) {
            cancelled = true;
            break;
        }
        // Apply any thread-affinity / thread-count changes requested since the last chunk.
        affinity.repin(session->big_core_mask.load(std::memory_order_acquire));
        syncThreads();

        const size_t chunk =
            std::min(static_cast<size_t>(n_batch), prompt_tokens.size() - offset);
        llama_batch_ext_clear(batch);
        bool build_ok = true;
        for (size_t i = 0; i < chunk; ++i) {
            const size_t token_index = offset + i;
            const int32_t idx =
                llama_batch_ext_add_token(batch, 0, prompt_tokens[token_index]);
            if (idx < 0) {
                build_ok = false;
                break;
            }
            const llama_pos pos = static_cast<llama_pos>(token_index);
            if (!llama_batch_ext_set_pos(batch, idx, &pos)) {
                build_ok = false;
                break;
            }
            // Only the final prompt token needs logits for the first sample.
            if (token_index + 1 == prompt_tokens.size() &&
                !llama_batch_ext_set_output_logits(batch, idx, true)) {
                build_ok = false;
                break;
            }
        }
        if (!build_ok) {
            failed = true;
            break;
        }

        const int32_t rc = llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (rc != 0) {
            if (rc == 2) {
                cancelled = true;
            } else {
                failed = true;
                __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                                    "nativeGenerateStream: prompt decode failed (rc=%d, "
                                    "offset=%zu, chunk=%zu)",
                                    rc, offset, chunk);
            }
            // A failed/aborted llama_process can leave partially-applied KV state, so reset it.
            session->clearKvCache();
            break;
        }
        cached.insert(cached.end(),
                      prompt_tokens.begin() + static_cast<std::ptrdiff_t>(offset),
                      prompt_tokens.begin() +
                          static_cast<std::ptrdiff_t>(offset + chunk));
        offset += chunk;
    }
    const int64_t prompt_end_ns = nowNs();
    const int64_t prompt_eval_ns = std::max<int64_t>(0, prompt_end_ns - prompt_start_ns);

    // ---------------- sampler chain ----------------
    const bool prompt_complete = !cancelled && !failed && offset == prompt_tokens.size();
    llama_sampler* chain = nullptr;
    if (prompt_complete && max_tokens > 0) {
        llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
        sparams.no_perf = true;
        chain = llama_sampler_chain_init(sparams);
        if (chain == nullptr) {
            failed = true;
        } else {
            const int32_t n_vocab = llama_vocab_n_tokens(vocab);

            // Penalties (repetition / presence / frequency) first so they apply to the raw
            // candidate set.
            const int32_t penalty_last_n = repeat_last_n > 0 ? repeat_last_n : 0;
            const float penalty_repeat =
                (std::isfinite(repeat_penalty) && repeat_penalty > 0.0f) ? repeat_penalty : 1.0f;
            const float penalty_freq =
                std::isfinite(frequency_penalty) ? frequency_penalty : 0.0f;
            const float penalty_present =
                std::isfinite(presence_penalty) ? presence_penalty : 0.0f;
            if (penalty_last_n > 0 &&
                (penalty_repeat != 1.0f || penalty_freq != 0.0f || penalty_present != 0.0f)) {
                llama_sampler_chain_add(
                    chain, llama_sampler_init_penalties(n_vocab, penalty_last_n,
                                                        penalty_repeat, penalty_freq,
                                                        penalty_present));
            }

            // Grammar constraint. It must run before top-k/top-p/min-p/temperature: those
            // truncate the candidate set and could otherwise discard every grammar-valid token.
            if (json_mode == JNI_TRUE) {
                llama_sampler* grammar = llama_sampler_init_grammar(vocab, kJsonGbnf, "root");
                if (grammar != nullptr) {
                    llama_sampler_chain_add(chain, grammar);
                } else {
                    __android_log_print(ANDROID_LOG_WARN, kLogTag,
                                        "JSON grammar init failed; continuing without grammar");
                }
            }

            if (top_k > 0) {
                llama_sampler_chain_add(chain, llama_sampler_init_top_k(top_k));
            }
            if (std::isfinite(top_p) && top_p > 0.0f) {
                llama_sampler_chain_add(
                    chain, llama_sampler_init_top_p(std::min(1.0f, top_p), 1));
            }
            if (std::isfinite(min_p) && min_p > 0.0f) {
                llama_sampler_chain_add(
                    chain, llama_sampler_init_min_p(std::min(1.0f, min_p), 1));
            }

            const bool greedy = !(std::isfinite(temperature) && temperature > 0.0f);
            if (!greedy) {
                llama_sampler_chain_add(chain, llama_sampler_init_temp(temperature));
            }
            if (greedy) {
                llama_sampler_chain_add(chain, llama_sampler_init_greedy());
            } else {
                const uint32_t seed_u = seed < 0 ? LLAMA_DEFAULT_SEED
                                                 : static_cast<uint32_t>(seed);
                llama_sampler_chain_add(chain, llama_sampler_init_dist(seed_u));
            }
        }
    }

    // ---------------- streaming callback plumbing ----------------
    bool callback_alive = true;
    auto emitBytes = [&](const uint8_t* data, size_t len) -> bool {
        if (!callback_alive || len == 0) {
            return true;
        }
        if (env->ExceptionCheck()) {
            callback_alive = false;
            return false;
        }
        jbyteArray bytes = env->NewByteArray(static_cast<jsize>(len));
        if (bytes == nullptr) {
            callback_alive = false;
            return false;
        }
        env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(len),
                                reinterpret_cast<const jbyte*>(data));
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(bytes);
            callback_alive = false;
            return false;
        }
        const jboolean keep_going = env->CallBooleanMethod(callback, on_token, bytes);
        env->DeleteLocalRef(bytes);
        if (env->ExceptionCheck()) {
            // Propagate the Kotlin exception after we have cleaned up native resources.
            callback_alive = false;
            return false;
        }
        if (keep_going == JNI_FALSE) {
            // Caller asked to stop (stop sequence matched / consumer gone). Stop promptly,
            // but this is not an external cancellation.
            callback_alive = false;
            return false;
        }
        return true;
    };

    std::string holdback;
    auto flushCompleteHoldback = [&]() -> bool {
        const size_t complete = utf8CompletePrefixLength(holdback);
        if (complete == 0) {
            return true;
        }
        const bool ok =
            emitBytes(reinterpret_cast<const uint8_t*>(holdback.data()), complete);
        holdback.erase(0, complete);
        return ok;
    };

    // ---------------- decode loop ----------------
    int64_t completion_tokens = 0;
    const int64_t eval_start_ns = prompt_end_ns;
    int64_t eval_end_ns = eval_start_ns;

    std::string think_start_tag = "<think>";
    std::string think_end_tag = "</think>";
    if (think_start_utf8 != nullptr) {
        std::string tmp;
        if (readByteArray(env, think_start_utf8, tmp) && !tmp.empty()) {
            think_start_tag = std::move(tmp);
        }
    }
    if (think_end_utf8 != nullptr) {
        std::string tmp;
        if (readByteArray(env, think_end_utf8, tmp) && !tmp.empty()) {
            think_end_tag = std::move(tmp);
        }
    }
    bool inside_thinking = (starts_inside_thinking == JNI_TRUE);
    bool thinking_closed = false;
    int32_t thinking_tokens_used = 0;
    std::string tag_window;
    const size_t tag_window_cap =
        std::max<size_t>(64, std::max(think_start_tag.size(), think_end_tag.size()) * 2 + 8);

    // Thinking markers are often CONTROL tokens (for example Qwen's </think>). The normal
    // detokenizer drops CONTROL tokens, which would leave the Kotlin parser stuck in thinking
    // mode. Preserve only the control tokens that belong to the configured thinking tags.
    std::unordered_set<llama_token> preserved_special_tokens;
    auto collectPreservedTagTokens = [&](const std::string& tag) {
        std::vector<llama_token> tag_tokens;
        if (!tokenizeUtf8(vocab, tag, false, true, tag_tokens)) {
            return;
        }
        for (llama_token t : tag_tokens) {
            std::string normal_piece;
            if (!tokenToPiece(vocab, t, normal_piece) || normal_piece.empty()) {
                preserved_special_tokens.insert(t);
            }
        }
    };
    collectPreservedTagTokens(think_start_tag);
    collectPreservedTagTokens(think_end_tag);

    if (chain != nullptr) {
        for (int32_t step = 0; step < max_tokens; ++step) {
            if (session->cancel_flag.load(std::memory_order_acquire)) {
                cancelled = true;
                break;
            }
            if (!callback_alive) {
                break;
            }

            const llama_token id = llama_sampler_sample(chain, ctx, -1);
            if (id == LLAMA_TOKEN_NULL) {
                failed = true;
                break;
            }
            if (llama_vocab_is_eog(vocab, id)) {
                stopped_by_eog = true;
                break;
            }

            std::string piece;
            if (!tokenToPiece(vocab, id, piece)) {
                failed = true;
                break;
            }
            if (piece.empty() && preserved_special_tokens.count(id) != 0) {
                if (!tokenToPiece(vocab, id, piece, true)) {
                    failed = true;
                    break;
                }
            }
            ++completion_tokens;

            if (!piece.empty()) {
                holdback.append(piece);
                if (!flushCompleteHoldback()) {
                    // Callback returned false or threw; emitBytes has recorded which.
                    break;
                }
                tag_window.append(piece);
                if (tag_window.size() > tag_window_cap) {
                    tag_window.erase(0, tag_window.size() - tag_window_cap);
                }
                if (!inside_thinking && !thinking_closed &&
                    tag_window.find(think_start_tag) != std::string::npos) {
                    inside_thinking = true;
                    tag_window.clear();
                } else if (inside_thinking &&
                           tag_window.find(think_end_tag) != std::string::npos) {
                    inside_thinking = false;
                    thinking_closed = true;
                    tag_window.clear();
                }
            }

            bool force_close_thinking = false;
            if (thinking_budget > 0 && inside_thinking && !thinking_closed) {
                ++thinking_tokens_used;
                if (thinking_tokens_used >= thinking_budget) {
                    force_close_thinking = true;
                }
            }

            // Feed the generated token back for the next step unless cancellation or a full
            // context prevents it. The KV cache stays consistent: cached_tokens is only grown
            // after a successful llama_process().
            if (session->cancel_flag.load(std::memory_order_acquire)) {
                cancelled = true;
                break;
            }
            if (!callback_alive) {
                break;
            }
            if (cached.size() >= static_cast<size_t>(n_ctx)) {
                break;
            }

            affinity.repin(session->big_core_mask.load(std::memory_order_acquire));
            syncThreads();

            std::vector<llama_token> step_tokens;
            step_tokens.push_back(id);
            if (force_close_thinking) {
                const std::string close_seq = "\n" + think_end_tag + "\n";
                std::vector<llama_token> close_tokens;
                if (tokenizeUtf8(vocab, close_seq, false, true, close_tokens) &&
                    !close_tokens.empty()) {
                    holdback.append(close_seq);
                    if (!flushCompleteHoldback()) {
                        break;
                    }
                    for (llama_token ct : close_tokens) {
                        if (cached.size() + step_tokens.size() < static_cast<size_t>(n_ctx)) {
                            step_tokens.push_back(ct);
                        }
                    }
                    inside_thinking = false;
                    thinking_closed = true;
                    tag_window.clear();
                }
            }

            llama_batch_ext_clear(batch);
            bool step_build_ok = true;
            for (size_t si = 0; si < step_tokens.size(); ++si) {
                const int32_t idx = llama_batch_ext_add_token(batch, 0, step_tokens[si]);
                if (idx < 0) {
                    step_build_ok = false;
                    break;
                }
                const llama_pos pos = static_cast<llama_pos>(cached.size() + si);
                const bool need_logits = (si + 1 == step_tokens.size());
                if (!llama_batch_ext_set_pos(batch, idx, &pos) ||
                    (need_logits && !llama_batch_ext_set_output_logits(batch, idx, true))) {
                    step_build_ok = false;
                    break;
                }
            }
            if (!step_build_ok) {
                failed = true;
                break;
            }
            const int32_t rc = llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
            if (rc != 0) {
                if (rc == 2) {
                    cancelled = true;
                } else {
                    failed = true;
                    __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                                        "nativeGenerateStream: token decode failed (rc=%d)",
                                        rc);
                }
                session->clearKvCache();
                break;
            }
            cached.insert(cached.end(), step_tokens.begin(), step_tokens.end());
        }

        eval_end_ns = nowNs();
        llama_sampler_free(chain);
        chain = nullptr;
    }

    // Flush any bytes still held back (e.g. a trailing incomplete UTF-8 sequence at EOS).
    if (callback_alive && !holdback.empty()) {
        emitBytes(reinterpret_cast<const uint8_t*>(holdback.data()), holdback.size());
        holdback.clear();
    }

    const int64_t eval_ns = std::max<int64_t>(0, eval_end_ns - eval_start_ns);

    __android_log_print(
        ANDROID_LOG_DEBUG, kLogTag,
        "nativeGenerateStream: prompt=%lld, completion=%lld, reused=%lld, "
        "prompt_eval=%.2f ms, eval=%.2f ms, eog=%d, cancelled=%d",
        static_cast<long long>(prompt_token_count),
        static_cast<long long>(completion_tokens), static_cast<long long>(kv_reused),
        static_cast<double>(prompt_eval_ns) / 1.0e6, static_cast<double>(eval_ns) / 1.0e6,
        stopped_by_eog ? 1 : 0, (cancelled || failed) ? 1 : 0);

    // A failed request is surfaced through the cancelled flag: NativeGenStats has no separate
    // error field, and Kotlin then reports the stream as not completed normally.
    return makeStats(prompt_token_count, completion_tokens, kv_reused, prompt_eval_ns, eval_ns,
                     stopped_by_eog, cancelled || failed);
}

JNIEXPORT void JNICALL JNI_FN(nativeCancel)(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto session = lookupSession(handle);
    if (session == nullptr) {
        return;
    }
    session->cancel_flag.store(true, std::memory_order_release);
}

JNIEXPORT jfloatArray JNICALL JNI_FN(nativeEmbed)(JNIEnv* env, jobject /*thiz*/, jlong handle,
                                                  jbyteArray text_utf8) {
    ContextAccess access(handle);
    LlamaSession* session = access.get();
    if (session == nullptr || session->ctx == nullptr || session->model == nullptr ||
        session->vocab == nullptr || session->batch == nullptr) {
        return emptyFloatArray(env);
    }

    session->cancel_flag.store(false, std::memory_order_release);
    const llama_vocab* vocab = session->vocab;
    llama_context* ctx = session->ctx;
    llama_batch_ext* batch = session->batch;

    // Apply the latest desired thread counts before the embedding pass (single call site on the
    // embedding thread, so this cannot race with nativeUpdateThreads()).
    {
        int32_t decode_threads = session->decode_threads.load(std::memory_order_acquire);
        if (decode_threads < 1) {
            decode_threads = 1;
        }
        int32_t prefill_threads = session->prefill_threads.load(std::memory_order_acquire);
        if (prefill_threads < 1) {
            prefill_threads = decode_threads;
        }
        llama_set_n_threads(ctx, decode_threads, prefill_threads);
    }

    std::string text;
    if (!readByteArray(env, text_utf8, text)) {
        return emptyFloatArray(env);
    }

    std::vector<llama_token> tokens;
    if (!tokenizeUtf8(vocab, text, true, true, tokens)) {
        return emptyFloatArray(env);
    }
    appendFallbackBos(vocab, tokens);

    const bool has_encoder = llama_model_has_encoder(session->model);
    const bool has_decoder = llama_model_has_decoder(session->model);
    // Encoder-only models (e.g. T5 encoder) need llama_process(ENCODE); decoder-only and
    // encoder-decoder models go through DECODE so pooling/embedding extraction works.
    const bool use_encode = has_encoder && !has_decoder;

    const int32_t n_ctx =
        session->n_ctx > 0 ? session->n_ctx : static_cast<int32_t>(llama_n_ctx(ctx));
    int32_t token_limit;
    if (use_encode) {
        const uint32_t ubatch = session->n_ubatch > 0 ? session->n_ubatch : llama_n_ubatch(ctx);
        token_limit = ubatch > 0 ? static_cast<int32_t>(ubatch) : 256;
    } else {
        token_limit = session->n_batch > 0 ? static_cast<int32_t>(session->n_batch)
                                           : static_cast<int32_t>(llama_n_batch(ctx));
    }
    if (n_ctx > 0 && token_limit > n_ctx) {
        token_limit = n_ctx;
    }
    if (token_limit < 1) {
        token_limit = 1;
    }
    if (tokens.size() > static_cast<size_t>(token_limit)) {
        // Keep the beginning of long inputs; this matches how embedding models are normally fed.
        tokens.resize(static_cast<size_t>(token_limit));
    }

    // Switch to embedding output and start from a clean KV cache / prefix state.
    llama_set_embeddings(ctx, true);
    if (!session->cached_tokens.empty()) session->clearKvCache();

    bool ok = true;
    llama_batch_ext_clear(batch);
    for (size_t i = 0; i < tokens.size(); ++i) {
        const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (idx < 0) {
            ok = false;
            break;
        }
        const llama_pos pos = static_cast<llama_pos>(i);
        if (!llama_batch_ext_set_pos(batch, idx, &pos) ||
            !llama_batch_ext_set_output_embd(batch, idx, true)) {
            ok = false;
            break;
        }
    }
    if (ok) {
        const int32_t rc = llama_process(
            ctx, use_encode ? LLAMA_PROCESS_TYPE_ENCODE : LLAMA_PROCESS_TYPE_DECODE, batch);
        if (rc != 0) {
            ok = false;
            __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                                "nativeEmbed: llama_process failed (rc=%d, encode=%d)", rc,
                                use_encode ? 1 : 0);
        }
    }

    const enum llama_pooling_type pooling = llama_pooling_type(ctx);
    int32_t dim = llama_model_n_embd_out(session->model);
    if (dim <= 0) {
        dim = llama_model_n_embd(session->model);
    }
    if (pooling == LLAMA_POOLING_TYPE_RANK) {
        dim = static_cast<int32_t>(llama_model_n_cls_out(session->model));
    }

    jfloatArray result = nullptr;
    if (ok && dim > 0) {
        const float* seq = nullptr;
        if (pooling != LLAMA_POOLING_TYPE_NONE) {
            seq = llama_get_embeddings_seq(ctx, 0);
        }
        const float* ith = seq != nullptr ? nullptr : llama_get_embeddings_ith(ctx, -1);

        auto publish = [&](const float* data) {
            std::vector<float> out(static_cast<size_t>(dim));
            double norm2 = 0.0;
            for (int32_t i = 0; i < dim; ++i) {
                const double v = static_cast<double>(data[i]);
                out[static_cast<size_t>(i)] = static_cast<float>(v);
                norm2 += v * v;
            }
            // L2-normalize to a unit vector. A zero vector is left as zeros.
            if (norm2 > 1e-24) {
                const float inv_norm = static_cast<float>(1.0 / std::sqrt(norm2));
                for (float& v : out) {
                    v *= inv_norm;
                }
            }
            jfloatArray array = env->NewFloatArray(dim);
            if (array != nullptr) {
                env->SetFloatArrayRegion(array, 0, dim, out.data());
                result = array;
            }
        };

        if (seq != nullptr) {
            publish(seq);
        } else if (pooling == LLAMA_POOLING_TYPE_NONE) {
            // Per-token embeddings: mean-pool them (as the bridge contract requests), falling
            // back to the last token if the full matrix is unavailable.
            const float* all = llama_get_embeddings(ctx);
            if (all != nullptr && !tokens.empty()) {
                std::vector<double> sum(static_cast<size_t>(dim), 0.0);
                for (size_t t = 0; t < tokens.size(); ++t) {
                    const float* row = all + t * static_cast<size_t>(dim);
                    for (int32_t j = 0; j < dim; ++j) {
                        sum[static_cast<size_t>(j)] += static_cast<double>(row[j]);
                    }
                }
                const double inv_count = 1.0 / static_cast<double>(tokens.size());
                std::vector<float> mean(static_cast<size_t>(dim));
                double norm2 = 0.0;
                for (int32_t j = 0; j < dim; ++j) {
                    const double v = sum[static_cast<size_t>(j)] * inv_count;
                    mean[static_cast<size_t>(j)] = static_cast<float>(v);
                    norm2 += v * v;
                }
                if (norm2 > 1e-24) {
                    const float inv_norm = static_cast<float>(1.0 / std::sqrt(norm2));
                    for (float& v : mean) {
                        v *= inv_norm;
                    }
                }
                result = env->NewFloatArray(dim);
                if (result != nullptr) {
                    env->SetFloatArrayRegion(result, 0, dim, mean.data());
                }
            } else if (ith != nullptr) {
                publish(ith);
            }
        } else if (ith != nullptr) {
            publish(ith);
        }
    }

    // Restore the context to its configured mode and drop the embedding pass's KV entries so
    // the next generation starts with a cache that matches cached_tokens (empty).
    llama_set_embeddings(ctx, session->embeddings_enabled);
    session->clearKvCache();

    if (result == nullptr) {
        return emptyFloatArray(env);
    }
    return result;
}

JNIEXPORT jfloatArray JNICALL JNI_FN(nativeScoreNextTokenLogits)(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jbyteArray prompt_utf8,
    jobjectArray label_candidates) {
    ContextAccess access(handle);
    LlamaSession* session = access.get();
    if (session == nullptr || session->ctx == nullptr || session->model == nullptr ||
        session->vocab == nullptr || session->batch == nullptr || label_candidates == nullptr) {
        return emptyFloatArray(env);
    }

    const llama_vocab* vocab = session->vocab;
    llama_context* ctx = session->ctx;
    llama_batch_ext* batch = session->batch;
    session->cancel_flag.store(false, std::memory_order_release);

    const int32_t decode_threads = std::max<int32_t>(1, session->decode_threads.load(std::memory_order_acquire));
    const int32_t prefill_threads = std::max<int32_t>(1, session->prefill_threads.load(std::memory_order_acquire));
    llama_set_n_threads(ctx, decode_threads, prefill_threads);
    ScopedCpuAffinity affinity(session->big_core_mask.load(std::memory_order_acquire));

    std::string prompt;
    if (!readByteArray(env, prompt_utf8, prompt)) {
        return emptyFloatArray(env);
    }
    std::vector<std::string> candidate_groups = jstringArrayToUtf8(env, label_candidates);
    if (env->ExceptionCheck() || candidate_groups.empty()) {
        return emptyFloatArray(env);
    }

    std::vector<llama_token> tokens;
    if (!tokenizeUtf8(vocab, prompt, false, true, tokens)) {
        return emptyFloatArray(env);
    }
    appendFallbackBos(vocab, tokens);

    const int32_t n_ctx = session->n_ctx > 0 ? session->n_ctx : static_cast<int32_t>(llama_n_ctx(ctx));
    int32_t n_batch = session->n_batch > 0 ? static_cast<int32_t>(session->n_batch)
                                           : static_cast<int32_t>(llama_n_batch(ctx));
    if (n_batch < 1) n_batch = 1;
    trimPromptTokens(vocab, tokens, n_ctx, 2);

    llama_set_embeddings(ctx, false);
    if (!session->cached_tokens.empty()) session->clearKvCache();

    bool ok = true;
    size_t offset = 0;
    while (offset < tokens.size()) {
        if (session->cancel_flag.load(std::memory_order_acquire)) {
            ok = false;
            break;
        }
        const size_t chunk = std::min(static_cast<size_t>(n_batch), tokens.size() - offset);
        llama_batch_ext_clear(batch);
        for (size_t i = 0; i < chunk; ++i) {
            const size_t tok_idx = offset + i;
            const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[tok_idx]);
            if (idx < 0) {
                ok = false;
                break;
            }
            const llama_pos pos = static_cast<llama_pos>(tok_idx);
            const bool need_logits = (tok_idx + 1 == tokens.size());
            if (!llama_batch_ext_set_pos(batch, idx, &pos) ||
                (need_logits && !llama_batch_ext_set_output_logits(batch, idx, true))) {
                ok = false;
                break;
            }
        }
        if (!ok) break;
        if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            ok = false;
            break;
        }
        offset += chunk;
    }

    std::vector<float> out;
    if (ok) {
        const float* logits = llama_get_logits_ith(ctx, -1);
        const int32_t n_vocab = llama_vocab_n_tokens(vocab);
        if (logits != nullptr && n_vocab > 0) {
            out.reserve(candidate_groups.size() + 1);
            out.push_back(static_cast<float>(tokens.size()));
            for (const std::string& group : candidate_groups) {
                float best = -1.0e9f;
                bool found = false;
                size_t start = 0;
                while (start <= group.size()) {
                    const size_t comma = group.find(',', start);
                    const std::string variant = (comma == std::string::npos)
                                                    ? group.substr(start)
                                                    : group.substr(start, comma - start);
                    if (!variant.empty()) {
                        std::vector<llama_token> vtoks;
                        if (tokenizeUtf8(vocab, variant, false, false, vtoks) && !vtoks.empty()) {
                            const llama_token tid = vtoks[0];
                            if (tid >= 0 && tid < n_vocab) {
                                best = found ? std::max(best, logits[tid]) : logits[tid];
                                found = true;
                            }
                        }
                    }
                    if (comma == std::string::npos) break;
                    start = comma + 1;
                }
                out.push_back(found ? best : -1.0e9f);
            }
        }
    }

    llama_set_embeddings(ctx, session->embeddings_enabled);
    session->clearKvCache();

    if (out.empty()) {
        return emptyFloatArray(env);
    }
    jfloatArray arr = env->NewFloatArray(static_cast<jsize>(out.size()));
    if (arr == nullptr) {
        return emptyFloatArray(env);
    }
    env->SetFloatArrayRegion(arr, 0, static_cast<jsize>(out.size()), out.data());
    return arr;
}

JNIEXPORT jfloatArray JNICALL JNI_FN(nativeScoreMarkerEmbeddings)(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jbyteArray prompt_utf8,
    jint column_index, jint /*max_head_tokens*/) {
    ContextAccess access(handle);
    LlamaSession* session = access.get();
    if (session == nullptr || session->ctx == nullptr || session->model == nullptr ||
        session->vocab == nullptr || session->batch == nullptr) {
        return emptyFloatArray(env);
    }

    const llama_vocab* vocab = session->vocab;
    llama_context* ctx = session->ctx;
    llama_batch_ext* batch = session->batch;
    session->cancel_flag.store(false, std::memory_order_release);

    const int32_t decode_threads = std::max<int32_t>(1, session->decode_threads.load(std::memory_order_acquire));
    const int32_t prefill_threads = std::max<int32_t>(1, session->prefill_threads.load(std::memory_order_acquire));
    llama_set_n_threads(ctx, decode_threads, prefill_threads);
    ScopedCpuAffinity affinity(session->big_core_mask.load(std::memory_order_acquire));

    std::string prompt;
    if (!readByteArray(env, prompt_utf8, prompt)) {
        return emptyFloatArray(env);
    }

    std::vector<llama_token> tokens;
    if (!tokenizeUtf8(vocab, prompt, false, true, tokens) || tokens.empty()) {
        return emptyFloatArray(env);
    }

    const llama_token mask_tok = llama_vocab_mask(vocab);
    const llama_token sep_tok = llama_vocab_sep(vocab) != LLAMA_TOKEN_NULL
                                    ? llama_vocab_sep(vocab)
                                    : llama_vocab_eos(vocab);
    if (mask_tok == LLAMA_TOKEN_NULL) {
        return emptyFloatArray(env);
    }

    const bool has_encoder = llama_model_has_encoder(session->model);
    const bool has_decoder = llama_model_has_decoder(session->model);
    const bool use_encode = has_encoder && !has_decoder;

    const int32_t n_ctx = session->n_ctx > 0 ? session->n_ctx : static_cast<int32_t>(llama_n_ctx(ctx));
    int32_t limit = use_encode
                        ? static_cast<int32_t>(session->n_ubatch > 0 ? session->n_ubatch : llama_n_ubatch(ctx))
                        : static_cast<int32_t>(session->n_batch > 0 ? session->n_batch : llama_n_batch(ctx));
    if (n_ctx > 0 && limit > n_ctx) limit = n_ctx;
    if (limit < 1) limit = 1;
    if (tokens.size() > static_cast<size_t>(limit)) {
        tokens.resize(static_cast<size_t>(limit));
        if (sep_tok != LLAMA_TOKEN_NULL && !tokens.empty()) {
            tokens.back() = sep_tok;
        }
    }

    std::vector<int32_t> marker_positions;
    for (size_t i = 0; i < tokens.size(); ++i) {
        if (tokens[i] == mask_tok) {
            marker_positions.push_back(static_cast<int32_t>(i));
        }
    }
    if (marker_positions.empty()) {
        return emptyFloatArray(env);
    }

    llama_set_embeddings(ctx, true);
    if (!session->cached_tokens.empty()) session->clearKvCache();

    bool ok = true;
    llama_batch_ext_clear(batch);
    for (size_t i = 0; i < tokens.size(); ++i) {
        const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (idx < 0) {
            ok = false;
            break;
        }
        const llama_pos pos = static_cast<llama_pos>(i);
        if (!llama_batch_ext_set_pos(batch, idx, &pos) ||
            !llama_batch_ext_set_output_embd(batch, idx, true)) {
            ok = false;
            break;
        }
    }
    if (ok) {
        const int32_t rc = llama_process(
            ctx, use_encode ? LLAMA_PROCESS_TYPE_ENCODE : LLAMA_PROCESS_TYPE_DECODE, batch);
        if (rc != 0) {
            ok = false;
            __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                                "nativeScoreMarkerEmbeddings: llama_process failed (rc=%d)", rc);
        }
    }

    std::vector<float> out;
    if (ok) {
        int32_t n_embd_out = llama_model_n_embd_out(session->model);
        if (n_embd_out <= 0) n_embd_out = llama_model_n_embd(session->model);
        if (n_embd_out > 0 && column_index >= 0 && column_index < n_embd_out) {
            out.reserve(marker_positions.size() + 1);
            out.push_back(static_cast<float>(tokens.size()));
            for (int32_t pos : marker_positions) {
                const float* embd = llama_get_embeddings_ith(ctx, pos);
                if (embd == nullptr) {
                    out.clear();
                    break;
                }
                out.push_back(embd[column_index]);
            }
        }
    }

    llama_set_embeddings(ctx, session->embeddings_enabled);
    session->clearKvCache();

    if (out.empty()) {
        return emptyFloatArray(env);
    }
    jfloatArray arr = env->NewFloatArray(static_cast<jsize>(out.size()));
    if (arr == nullptr) {
        return emptyFloatArray(env);
    }
    env->SetFloatArrayRegion(arr, 0, static_cast<jsize>(out.size()), out.data());
    return arr;
}

} // extern "C"

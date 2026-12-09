#include <jni.h>
#include "llama.h"
#include "ggml-cpu.h"
#include <array>
#include <chrono>
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <unordered_map>
#include <vector>

#if defined(AURORA_GGUF_WITH_KLEIDIAI) && defined(__ANDROID__) && defined(__aarch64__)
#include <asm/hwcap.h>
#include <sys/auxv.h>
#endif

namespace {
constexpr int MAX_CONTEXT = 8192, MAX_OUTPUT = 4096, MAX_MESSAGES = 96;
constexpr int MAX_PROMPT_CHARS = 1000000, MAX_PROMPT_BYTES = 4000000;
constexpr size_t MAX_OUTPUT_BYTES = 262144;

using Clock = std::chrono::steady_clock;
using Metrics = std::array<jlong, 4>;
jlong elapsed_ns(Clock::time_point start) {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(Clock::now() - start).count();
}

struct Model {
    llama_model *model = nullptr;
    llama_context *context = nullptr;
    ggml_threadpool_t decode_pool = nullptr;
    ggml_threadpool_t prefill_pool = nullptr;
    int limit = 0, batch = 128;
    std::mutex work, metrics_lock;
    Metrics metrics{};
    std::atomic<bool> stop{false}, closed{false};

    // Context may hold raw refs into both pools. No caller can destroy this Model
    // while active JNI work retains its shared_ptr; release context before workers.
    ~Model() {
        if (context) llama_free(context);
        if (decode_pool) ggml_threadpool_free(decode_pool);
        if (prefill_pool) ggml_threadpool_free(prefill_pool);
        if (model) llama_model_free(model);
    }
    void attach_pools(int decode_threads, int prefill_threads) {
        auto decode_params = ggml_threadpool_params_default(decode_threads);
        if (decode_threads != prefill_threads) {
            auto prefill_params = ggml_threadpool_params_default(prefill_threads);
            prefill_pool = ggml_threadpool_new(&prefill_params);
            if (!prefill_pool) throw std::runtime_error("Cannot create the GGUF prefill CPU pool.");
            // Follow upstream defaults: batch pool starts ready, regular pool paused.
            decode_params.paused = true;
        }
        decode_pool = ggml_threadpool_new(&decode_params);
        if (!decode_pool) throw std::runtime_error("Cannot create the GGUF decode CPU pool.");
        llama_attach_threadpool(context, decode_pool, prefill_pool);
    }
    bool cancelled() const {
        return closed.load(std::memory_order_acquire) || stop.load(std::memory_order_relaxed);
    }
};

// Snapshot is published at the end of one call (including partial counts when
// stopped). A JNI callback may read the previous snapshot without taking work.
struct TurnMetrics {
    Model &m;
    Metrics values{};
    ~TurnMetrics() {
        std::lock_guard<std::mutex> hold(m.metrics_lock);
        m.metrics = values;
    }
};
std::mutex registry_lock;
std::unordered_map<jlong, std::shared_ptr<Model>> registry;
jlong next_handle = 1;
std::once_flag initialized;

void fail(JNIEnv *env, const char *klass, const char *message) {
    if (env->ExceptionCheck()) return;
    if (auto cls = env->FindClass(klass)) {
        env->ThrowNew(cls, message);
        env->DeleteLocalRef(cls);
    }
}
template <typename Result, typename F>
Result guard(JNIEnv *env, Result fallback, F fn) {
    try { return fn(); }
    catch (const std::invalid_argument &e) { fail(env, "java/lang/IllegalArgumentException", e.what()); }
    catch (const std::bad_alloc &) { fail(env, "java/lang/IllegalStateException", "Insufficient memory for the GGUF engine."); }
    catch (const std::exception &e) { fail(env, "java/lang/IllegalStateException", e.what()); }
    catch (...) { fail(env, "java/lang/IllegalStateException", "GGUF engine failed."); }
    return fallback;
}
std::shared_ptr<Model> lookup(jlong h) {
    std::lock_guard<std::mutex> hold(registry_lock);
    const auto it = registry.find(h);
    if (it == registry.end()) throw std::invalid_argument("GGUF model is closed.");
    return it->second;
}
bool abort_decode(void *p) { return static_cast<Model *>(p)->cancelled(); }

void utf8_add(std::string &out, uint32_t cp) {
    if (cp < 0x80) out.push_back(static_cast<char>(cp));
    else if (cp < 0x800) {
        out.push_back(static_cast<char>(0xc0 | (cp >> 6)));
        out.push_back(static_cast<char>(0x80 | (cp & 63)));
    } else if (cp < 0x10000) {
        out.push_back(static_cast<char>(0xe0 | (cp >> 12)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 63)));
        out.push_back(static_cast<char>(0x80 | (cp & 63)));
    } else {
        out.push_back(static_cast<char>(0xf0 | (cp >> 18)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 63)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 63)));
        out.push_back(static_cast<char>(0x80 | (cp & 63)));
    }
}
std::string to_utf8(JNIEnv *env, jstring input, int max_chars) {
    if (!input) throw std::invalid_argument("Missing GGUF input string.");
    const jsize n = env->GetStringLength(input);
    if (n > max_chars) throw std::invalid_argument("GGUF input string is too long.");
    std::string out;
    out.reserve(n);
    const jchar *p = env->GetStringChars(input, nullptr);
    if (!p) throw std::runtime_error("Unable to read GGUF input string.");
    struct Release { JNIEnv *env; jstring input; const jchar *p; ~Release() { env->ReleaseStringChars(input,p); } } release{env,input,p};
    for (jsize i = 0; i < n; ++i) {
        uint32_t cp = p[i];
        if (cp >= 0xd800 && cp <= 0xdbff && i + 1 < n && p[i+1] >= 0xdc00 && p[i+1] <= 0xdfff) {
            cp = 0x10000 + ((cp - 0xd800) << 10) + p[++i] - 0xdc00;
        } else if (cp == 0 || (cp >= 0xd800 && cp <= 0xdfff)) {
            cp = 0xfffd;
        }
        utf8_add(out, cp);
    }
    return out;
}

// Append complete Unicode scalars, retain incomplete terminal sequence across token pieces.
void consume_piece(std::string &pending, std::vector<jchar> &out, bool final) {
    size_t i = 0;
    while (i < pending.size()) {
        const auto first = static_cast<unsigned char>(pending[i]);
        int n = first < 0x80 ? 1 : first >= 0xc2 && first <= 0xdf ? 2 :
                first >= 0xe0 && first <= 0xef ? 3 : first >= 0xf0 && first <= 0xf4 ? 4 : 0;
        if (!n) { out.push_back(0xfffd); ++i; continue; }
        if (i + static_cast<size_t>(n) > pending.size()) {
            if (final) { out.push_back(0xfffd); i = pending.size(); }
            break;
        }
        uint32_t cp = first & (n == 1 ? 127 : (1u << (7 - n)) - 1);
        bool valid = true;
        for (int j = 1; j < n; ++j) {
            const auto v = static_cast<unsigned char>(pending[i+j]);
            if ((v & 0xc0) != 0x80) { valid = false; break; }
            cp = (cp << 6) | (v & 63);
        }
        if (!valid || (n == 2 && cp < 0x80) || (n == 3 && cp < 0x800) ||
            (n == 4 && cp < 0x10000) || cp > 0x10ffff || (cp >= 0xd800 && cp <= 0xdfff)) {
            out.push_back(0xfffd); ++i; continue;
        }
        if (cp >= 0x10000) {
            cp -= 0x10000;
            out.push_back(static_cast<jchar>(0xd800 | (cp >> 10)));
            out.push_back(static_cast<jchar>(0xdc00 | (cp & 1023)));
        } else { out.push_back(static_cast<jchar>(cp)); }
        i += n;
    }
    pending.erase(0, i);
}
jstring to_java(JNIEnv *env, const std::vector<jchar> &out) {
    static const jchar empty = 0;
    return env->NewString(out.empty() ? &empty : out.data(), static_cast<jsize>(out.size()));
}

struct Message { std::string role, text; };
std::vector<Message> messages(JNIEnv *env, jobjectArray roles, jobjectArray contents) {
    if (!roles || !contents) throw std::invalid_argument("Missing GGUF conversation.");
    const int n = env->GetArrayLength(roles);
    if (n < 1 || n > MAX_MESSAGES || env->GetArrayLength(contents) != n)
        throw std::invalid_argument("GGUF conversations must contain 1-96 paired messages.");
    std::vector<Message> out;
    out.reserve(n);
    int chars = 0;
    for (int i = 0; i < n; ++i) {
        auto r = static_cast<jstring>(env->GetObjectArrayElement(roles, i));
        auto t = static_cast<jstring>(env->GetObjectArrayElement(contents, i));
        if (env->ExceptionCheck() || !r || !t) throw std::invalid_argument("Invalid GGUF message.");
        chars += env->GetStringLength(t);
        if (chars > MAX_PROMPT_CHARS) throw std::invalid_argument("GGUF conversation is too long.");
        auto role = to_utf8(env, r, 12);
        if (role != "system" && role != "user" && role != "assistant")
            throw std::invalid_argument("Unsupported GGUF message role.");
        out.push_back({std::move(role), to_utf8(env, t, MAX_PROMPT_CHARS)});
        env->DeleteLocalRef(r);
        env->DeleteLocalRef(t);
    }
    return out;
}
std::vector<llama_token> prompt_tokens(const Model &m, const std::vector<Message> &messages) {
    std::vector<llama_chat_message> chat;
    chat.reserve(messages.size());
    size_t bytes = 0;
    for (const auto &msg : messages) {
        chat.push_back({msg.role.c_str(), msg.text.c_str()});
        bytes += msg.text.size() + msg.role.size();
    }
    const auto *vocab = llama_model_get_vocab(m.model);
    const char *tmpl = llama_model_chat_template(m.model, nullptr);
    std::string formatted;
    if (tmpl && *tmpl) {
        if (strnlen(tmpl, 262145) > 262144) throw std::invalid_argument("GGUF chat template is too long.");
        formatted.resize(std::min<size_t>(bytes * 2 + 4096, MAX_PROMPT_BYTES));
        int32_t n = llama_chat_apply_template(tmpl, chat.data(), chat.size(), true,
                                              formatted.data(), static_cast<int32_t>(formatted.size()));
        if (n < 0) throw std::invalid_argument("This GGUF chat template is not supported. Choose a standard instruct checkpoint.");
        if (n > MAX_PROMPT_BYTES) throw std::invalid_argument("Formatted GGUF chat is too long.");
        if (static_cast<size_t>(n) > formatted.size()) {
            formatted.resize(n);
            n = llama_chat_apply_template(tmpl, chat.data(), chat.size(), true, formatted.data(), n);
            if (n < 0 || static_cast<size_t>(n) > formatted.size()) throw std::runtime_error("GGUF chat template failed.");
        }
        formatted.resize(n);
    } else {
        // Base completion models may omit a chat template and have no ChatML tokens.
        for (const auto &msg : messages) formatted += msg.role + ": " + msg.text + "\n";
        formatted += "assistant:";
    }
    if (formatted.size() > MAX_PROMPT_BYTES) throw std::invalid_argument("Formatted GGUF chat is too long.");
    const auto format_size = static_cast<int32_t>(formatted.size());
    const bool parse_special = tmpl && *tmpl;
    int32_t n = llama_tokenize(vocab, formatted.data(), format_size, nullptr, 0, true, parse_special);
    if (n == INT32_MIN || n >= 0 || -n > MAX_PROMPT_BYTES)
        throw std::runtime_error("GGUF tokenization failed.");
    std::vector<llama_token> tokens(static_cast<size_t>(-n));
    n = llama_tokenize(vocab, formatted.data(), format_size, tokens.data(), static_cast<int32_t>(tokens.size()), true, parse_special);
    if (n <= 0 || static_cast<size_t>(n) > tokens.size()) throw std::runtime_error("GGUF tokenization failed.");
    tokens.resize(n);
    return tokens;
}

void quiet_log(ggml_log_level, const char *, void *) {}
bool has_opt_in_kernels() {
#if defined(AURORA_GGUF_WITH_KLEIDIAI) && defined(__ANDROID__) && defined(__aarch64__)
    // Eligibility only: upstream runtime selection additionally checks its kernels,
    // quantization, shapes and accessible CPU features. Never raise global -march.
    return (getauxval(AT_HWCAP) & HWCAP_ASIMDDP) || (getauxval(AT_HWCAP2) & HWCAP2_I8MM);
#else
    return false;
#endif
}
jlong open_model(JNIEnv *env, jstring path, jint context_tokens, jint decode_threads,
                 jint prefill_threads, bool persistent, bool experimental_kernels = false) {
    return guard<jlong>(env, 0, [&] {
        if (context_tokens < 128 || context_tokens > MAX_CONTEXT || decode_threads < 1 ||
            decode_threads > 8 || prefill_threads < 1 || prefill_threads > 8)
            throw std::invalid_argument("GGUF context or thread count is outside its safe bounds.");
        const auto file = to_utf8(env, path, 8192);
        if (file.empty()) throw std::invalid_argument("Missing GGUF file path.");
        std::call_once(initialized, [] { llama_log_set(quiet_log, nullptr); llama_backend_init(); });
        auto m = std::make_shared<Model>();
        auto mp = llama_model_default_params();
        mp.n_gpu_layers = 0;
        mp.load_mode = LLAMA_LOAD_MODE_MMAP;
        mp.use_extra_bufts = experimental_kernels && has_opt_in_kernels();
        mp.load_mtp = false;
        m->model = llama_model_load_from_file(file.c_str(), mp);
        if (!m->model) throw std::runtime_error("Cannot load this GGUF file or model architecture.");
        if (llama_model_has_encoder(m->model) || !llama_model_has_decoder(m->model))
            throw std::invalid_argument("This GGUF is not a decoder-only text model.");
        auto cp = llama_context_default_params();
        const int train = llama_model_n_ctx_train(m->model);
        cp.n_ctx = train > 0 ? std::min(context_tokens, train) : context_tokens;
        cp.n_batch = std::min<uint32_t>(cp.n_ctx, 128);
        cp.n_ubatch = cp.n_batch;
        cp.n_threads = decode_threads;
        cp.n_threads_batch = prefill_threads;
        cp.n_seq_max = 1;
        cp.offload_kqv = false;
        cp.abort_callback = abort_decode;
        cp.abort_callback_data = m.get();
        m->context = llama_init_from_model(m->model, cp);
        if (!m->context) throw std::runtime_error("Cannot allocate the GGUF context. Try a smaller model or context.");
        if (persistent) m->attach_pools(decode_threads, prefill_threads);
        m->batch = static_cast<int>(cp.n_batch);
        m->limit = std::min(static_cast<int>(cp.n_ctx), static_cast<int>(llama_n_ctx(m->context)));
        std::lock_guard<std::mutex> hold(registry_lock);
        if (registry.size() >= 4) throw std::runtime_error("Too many loaded GGUF models.");
        const jlong h = next_handle++;
        registry.emplace(h, std::move(m));
        return h;
    });
}
} // namespace
extern "C" JNIEXPORT jlong JNICALL Java_dev_nanochat_LocalGgufNative_open(
    JNIEnv *env, jobject, jstring path, jint context_tokens, jint threads) {
    return open_model(env, path, context_tokens, threads, threads, true);
}
extern "C" JNIEXPORT jlong JNICALL Java_dev_nanochat_LocalGgufNative_openWithOptions(
    JNIEnv *env, jobject, jstring path, jint context_tokens, jint decode_threads,
    jint prefill_threads, jboolean persistent) {
    return open_model(env, path, context_tokens, decode_threads, prefill_threads, persistent == JNI_TRUE);
}
// Dev/diagnostic only: the published generic library reports false. Explicit
// opt-in still falls back to baseline on unsupported hardware.
extern "C" JNIEXPORT jboolean JNICALL Java_dev_nanochat_LocalGgufNative_hasOptInKernels(
    JNIEnv *, jobject) {
    return has_opt_in_kernels() ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jlong JNICALL Java_dev_nanochat_LocalGgufNative_openWithKernelOptions(
    JNIEnv *env, jobject, jstring path, jint context_tokens, jint decode_threads,
    jint prefill_threads, jboolean persistent, jboolean experimental_kernels) {
    return open_model(env,path,context_tokens,decode_threads,prefill_threads,
                      persistent == JNI_TRUE,experimental_kernels == JNI_TRUE);
}
extern "C" JNIEXPORT jlongArray JNICALL Java_dev_nanochat_LocalGgufNative_stats(
    JNIEnv *env, jobject, jlong h) {
    return guard<jlongArray>(env, nullptr, [&]() -> jlongArray {
        auto m = lookup(h);
        Metrics metrics;
        {
            std::lock_guard<std::mutex> hold(m->metrics_lock);
            metrics = m->metrics;
        }
        auto data = env->NewLongArray(static_cast<jsize>(metrics.size()));
        if (data) env->SetLongArrayRegion(data, 0, static_cast<jsize>(metrics.size()), metrics.data());
        return data;
    });
}
extern "C" JNIEXPORT void JNICALL Java_dev_nanochat_LocalGgufNative_close(JNIEnv *, jobject, jlong h) {
    std::shared_ptr<Model> m;
    {
        std::lock_guard<std::mutex> hold(registry_lock);
        const auto it = registry.find(h);
        if (it == registry.end()) return;
        m = std::move(it->second);
        m->closed.store(true, std::memory_order_release);
        registry.erase(it);
    }
    m->stop.store(true, std::memory_order_relaxed);
}
extern "C" JNIEXPORT void JNICALL Java_dev_nanochat_LocalGgufNative_cancel(JNIEnv *, jobject, jlong h) {
    std::lock_guard<std::mutex> hold(registry_lock);
    const auto it = registry.find(h);
    if (it != registry.end()) it->second->stop.store(true, std::memory_order_relaxed);
}
extern "C" JNIEXPORT jint JNICALL Java_dev_nanochat_LocalGgufNative_limit(JNIEnv *env, jobject, jlong h) {
    return guard<jint>(env, 0, [&] { return lookup(h)->limit; });
}
extern "C" JNIEXPORT jint JNICALL Java_dev_nanochat_LocalGgufNative_count(
    JNIEnv *env, jobject, jlong h, jobjectArray roles, jobjectArray contents) {
    return guard<jint>(env, 0, [&] {
        auto m = lookup(h);
        std::lock_guard<std::mutex> lock(m->work);
        if (m->closed.load(std::memory_order_acquire)) throw std::invalid_argument("GGUF model is closed.");
        return static_cast<jint>(prompt_tokens(*m, messages(env, roles, contents)).size());
    });
}
extern "C" JNIEXPORT jstring JNICALL Java_dev_nanochat_LocalGgufNative_generate(
    JNIEnv *env, jobject, jlong h, jobjectArray roles, jobjectArray contents,
    jint max_tokens, jfloat temperature, jint top_k, jint seed, jobject listener) {
    return guard<jstring>(env, nullptr, [&]() -> jstring {
        if (!listener || max_tokens < 1 || max_tokens > MAX_OUTPUT || !std::isfinite(temperature) ||
            temperature < 0 || temperature > 3 || top_k < 1 || top_k > 512)
            throw std::invalid_argument("Invalid GGUF generation parameters.");
        auto m = lookup(h);
        std::lock_guard<std::mutex> lock(m->work);
        m->stop.store(false, std::memory_order_relaxed);
        // Closing a queued call cannot be undone by this generation resetting its abort flag.
        if (m->closed.load(std::memory_order_acquire)) throw std::invalid_argument("GGUF model is closed.");
        auto cancelled = [&] { return m->cancelled(); };
        TurnMetrics run{*m};
        const auto listener_cls = env->GetObjectClass(listener);
        if (!listener_cls) return nullptr;
        const auto callback = env->GetMethodID(listener_cls, "onToken", "(Ljava/lang/String;)V");
        env->DeleteLocalRef(listener_cls);
        if (!callback) return nullptr;

        auto tokens = prompt_tokens(*m, messages(env, roles, contents));
        const int count = static_cast<int>(tokens.size());
        if (count >= m->limit) throw std::invalid_argument("GGUF input fills the context. Shorten the conversation.");
        const int budget = std::min<int>(max_tokens, m->limit - count);
        if (auto memory = llama_get_memory(m->context)) llama_memory_clear(memory, true);
        std::vector<jchar> text;
        std::string pending;
        for (int start = 0; start < count && !cancelled(); start += m->batch) {
            const int n = std::min(m->batch, count - start);
            const auto tick = Clock::now();
            if (llama_decode(m->context, llama_batch_get_one(tokens.data() + start, n)) != 0) {
                if (cancelled()) return to_java(env, text);
                throw std::runtime_error("GGUF prompt evaluation failed.");
            }
            run.values[0] += n;
            run.values[1] += elapsed_ns(tick);
        }
        auto sampler = std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)>(
            llama_sampler_chain_init(llama_sampler_chain_default_params()), &llama_sampler_free);
        if (!sampler) throw std::runtime_error("Cannot create GGUF sampler.");
        if (temperature == 0) llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());
        else {
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_k(top_k));
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_temp(temperature));
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_dist(static_cast<uint32_t>(seed)));
        }
        size_t bytes = 0;
        const auto *vocab = llama_model_get_vocab(m->model);
        for (int i = 0; i < budget && !cancelled(); ++i) {
            auto token = llama_sampler_sample(sampler.get(), m->context, -1);
            if (llama_vocab_is_eog(vocab, token)) break;
            char stack[256];
            int n = llama_token_to_piece(vocab, token, stack, sizeof(stack), 0, false);
            std::vector<char> big;
            const char *piece = stack;
            if (n < 0) {
                if (n < -16384) throw std::runtime_error("GGUF token piece exceeds its bound.");
                big.resize(-n);
                n = llama_token_to_piece(vocab, token, big.data(), static_cast<int32_t>(big.size()), 0, false);
                piece = big.data();
            }
            if (n < 0) throw std::runtime_error("GGUF token decoding failed.");
            bytes += static_cast<size_t>(n);
            if (bytes > MAX_OUTPUT_BYTES) break;
            if (n > 0) {
                const auto before = text.size();
                pending.append(piece, n);
                consume_piece(pending, text, false);
                if (text.size() > before) {
                    jstring snapshot = to_java(env, text);
                    if (!snapshot) return nullptr;
                    env->CallVoidMethod(listener, callback, snapshot);
                    env->DeleteLocalRef(snapshot);
                    if (env->ExceptionCheck()) return nullptr;
                }
            }
            if (i + 1 < budget && !cancelled()) {
                const auto tick = Clock::now();
                const int code = llama_decode(m->context, llama_batch_get_one(&token, 1));
                if (code != 0) {
                    if (cancelled()) break;
                    throw std::runtime_error("GGUF generation failed.");
                }
                run.values[2]++;
                run.values[3] += elapsed_ns(tick);
            }
        }
        if (!cancelled()) consume_piece(pending, text, true);
        return to_java(env, text);
    });
}

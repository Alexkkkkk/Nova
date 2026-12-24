// JNI-мост между Kotlin-классом com.nova.app.ai.LlamaCppEngine и llama.cpp.
//
// Имена символов строятся по правилам JNI: Java_<пакет с '_'>_<Класс>_<метод>.
// Переименование пакета, класса или Kotlin-метода ломает линковку
// (UnsatisfiedLinkError на System.loadLibrary).
//
// This JNI library must always be compiled against the pinned llama.cpp source.
// CMake fails closed if the submodule is absent; do not build a stub inference library.

#ifndef NOVA_WITH_LLAMACPP
#error "Nova requires real llama.cpp inference; stub JNI builds are forbidden."
#endif

#include <jni.h>
#include <android/log.h>

#include <cstdint>
#include <chrono>
#include <cmath>
#include <atomic>
#include <algorithm>
#include <initializer_list>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <utility>
#include <vector>

#if defined(NOVA_WITH_LLAMACPP)
#include "llama.h"

bool parse_kv_type(const std::string& value, ggml_type* out) {
    if (out == nullptr) return false;
    if (value == "f16") { *out = GGML_TYPE_F16; return true; }
    if (value == "q8_0") { *out = GGML_TYPE_Q8_0; return true; }
    if (value == "q4_0") { *out = GGML_TYPE_Q4_0; return true; }
    return false;
}

llama_batch make_single_sequence_batch(
        const llama_token* tokens, int count, int start_position, int output_index) {
    llama_batch batch = llama_batch_init(count, 0, 1);
    if (batch.token == nullptr || batch.pos == nullptr || batch.n_seq_id == nullptr ||
        batch.seq_id == nullptr || batch.logits == nullptr) {
        llama_batch_free(batch);
        return {};
    }
    batch.n_tokens = count;
    for (int i = 0; i < count; ++i) {
        batch.token[i] = tokens[i];
        batch.pos[i] = start_position + i;
        batch.n_seq_id[i] = 1;
        batch.seq_id[i][0] = 0;
        batch.logits[i] = (i == output_index) ? 1 : 0;
    }
    return batch;
}
#endif

#define NOVA_LOG_TAG "NovaLlamaJni"
#define NOVA_LOGW(...) __android_log_print(ANDROID_LOG_WARN, NOVA_LOG_TAG, __VA_ARGS__)

namespace {

/**
 * Нативная сессия: модель, контекст и мьютекс.
 * Идентификатор хранится в реестре shared_ptr, а не как сырой указатель.
 */
struct Session {
    std::string model_path;
    int threads = 1;
    int threads_batch = 1;
    int context_tokens = 2048;
    int batch_size = 128;
    int micro_batch_size = 128;
    std::string cache_type_k = "q8_0";
    std::string cache_type_v = "q8_0";
    bool flash_attention = true;
    bool use_mmap = true;
    std::mutex mu;
    std::atomic<bool> cancel_generation{false};

#if defined(NOVA_WITH_LLAMACPP)
    llama_model* model = nullptr;
    llama_context* ctx = nullptr;
    const llama_vocab* vocab = nullptr;

    ~Session() {
        if (ctx != nullptr) {
            llama_free(ctx);
            ctx = nullptr;
        }
        if (model != nullptr) {
            llama_model_free(model);
            model = nullptr;
        }
    }
#endif
};

void append_utf8(std::string& out, uint32_t codepoint) {
    if (codepoint <= 0x7f) {
        out.push_back(static_cast<char>(codepoint));
    } else if (codepoint <= 0x7ff) {
        out.push_back(static_cast<char>(0xc0 | (codepoint >> 6)));
        out.push_back(static_cast<char>(0x80 | (codepoint & 0x3f)));
    } else if (codepoint <= 0xffff) {
        out.push_back(static_cast<char>(0xe0 | (codepoint >> 12)));
        out.push_back(static_cast<char>(0x80 | ((codepoint >> 6) & 0x3f)));
        out.push_back(static_cast<char>(0x80 | (codepoint & 0x3f)));
    } else {
        out.push_back(static_cast<char>(0xf0 | (codepoint >> 18)));
        out.push_back(static_cast<char>(0x80 | ((codepoint >> 12) & 0x3f)));
        out.push_back(static_cast<char>(0x80 | ((codepoint >> 6) & 0x3f)));
        out.push_back(static_cast<char>(0x80 | (codepoint & 0x3f)));
    }
}

std::string jstring_to_utf8(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const jsize length = env->GetStringLength(value);
    const jchar* chars = env->GetStringChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string result;
    result.reserve(static_cast<size_t>(length) * 3);
    for (jsize i = 0; i < length; ++i) {
        uint32_t codepoint = chars[i];
        if (codepoint >= 0xd800 && codepoint <= 0xdbff && i + 1 < length &&
            chars[i + 1] >= 0xdc00 && chars[i + 1] <= 0xdfff) {
            codepoint = 0x10000 + ((codepoint - 0xd800) << 10) + (chars[++i] - 0xdc00);
        } else if (codepoint >= 0xd800 && codepoint <= 0xdfff) {
            codepoint = 0xfffd;
        }
        append_utf8(result, codepoint);
    }
    env->ReleaseStringChars(value, chars);
    return result;
}

jstring utf8_to_jstring(JNIEnv* env, const std::string& value) {
    std::vector<jchar> utf16;
    utf16.reserve(value.size());
    for (size_t i = 0; i < value.size();) {
        const auto first = static_cast<uint8_t>(value[i]);
        uint32_t codepoint = 0xfffd;
        size_t count = 1;
        uint32_t minimum = 0;
        if (first <= 0x7f) {
            codepoint = first;
        } else if (first >= 0xc2 && first <= 0xdf) {
            codepoint = first & 0x1f;
            count = 2;
            minimum = 0x80;
        } else if (first >= 0xe0 && first <= 0xef) {
            codepoint = first & 0x0f;
            count = 3;
            minimum = 0x800;
        } else if (first >= 0xf0 && first <= 0xf4) {
            codepoint = first & 0x07;
            count = 4;
            minimum = 0x10000;
        }
        bool valid = i + count <= value.size();
        if (valid) {
            for (size_t j = 1; j < count; ++j) {
                const auto next = static_cast<uint8_t>(value[i + j]);
                if ((next & 0xc0) != 0x80) {
                    valid = false;
                    break;
                }
                codepoint = (codepoint << 6) | (next & 0x3f);
            }
            valid = valid && codepoint >= minimum && codepoint <= 0x10ffff &&
                    !(codepoint >= 0xd800 && codepoint <= 0xdfff);
        }
        if (!valid) {
            codepoint = 0xfffd;
            count = 1;
        }
        i += count;
        if (codepoint <= 0xffff) {
            utf16.push_back(static_cast<jchar>(codepoint));
        } else {
            codepoint -= 0x10000;
            utf16.push_back(static_cast<jchar>(0xd800 + (codepoint >> 10)));
            utf16.push_back(static_cast<jchar>(0xdc00 + (codepoint & 0x3ff)));
        }
    }
    static const jchar empty = 0;
    return env->NewString(utf16.empty() ? &empty : utf16.data(), static_cast<jsize>(utf16.size()));
}

void throw_illegal_state(JNIEnv* env, const std::string& message) {
    jclass clazz = env->FindClass("java/lang/IllegalStateException");
    if (clazz == nullptr) return;
    jmethodID constructor = env->GetMethodID(clazz, "<init>", "(Ljava/lang/String;)V");
    if (constructor == nullptr) {
        env->DeleteLocalRef(clazz);
        return;
    }
    jstring detail = utf8_to_jstring(env, message);
    if (detail != nullptr) {
        jthrowable exception = reinterpret_cast<jthrowable>(env->NewObject(clazz, constructor, detail));
        if (exception != nullptr) {
            env->Throw(exception);
            env->DeleteLocalRef(exception);
        }
    }
    if (detail != nullptr) env->DeleteLocalRef(detail);
    env->DeleteLocalRef(clazz);
}

std::mutex sessions_mutex;
std::unordered_map<jlong, std::shared_ptr<Session>> sessions;
std::atomic<jlong> next_session_handle{1};

jlong register_session(std::shared_ptr<Session> session) {
    const jlong handle = next_session_handle.fetch_add(1);
    std::lock_guard<std::mutex> guard(sessions_mutex);
    sessions.emplace(handle, std::move(session));
    return handle;
}

std::shared_ptr<Session> session_from_handle(jlong handle) {
    std::lock_guard<std::mutex> guard(sessions_mutex);
    const auto found = sessions.find(handle);
    return found == sessions.end() ? nullptr : found->second;
}

std::shared_ptr<Session> remove_session(jlong handle) {
    std::lock_guard<std::mutex> guard(sessions_mutex);
    const auto found = sessions.find(handle);
    if (found == sessions.end()) return nullptr;
    auto session = std::move(found->second);
    sessions.erase(found);
    return session;
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_nova_app_ai_LlamaCppEngine_nativeInit(
    JNIEnv* env,
    jobject /* thiz */,
    jstring model_path,
    jint threads,
    jint prefill_threads,
    jint context_tokens,
    jint batch_size) {
    const std::string path = jstring_to_utf8(env, model_path);
    if (path.empty()) {
        throw_illegal_state(env, "LlamaCppEngine: пустой путь к GGUF");
        return 0;
    }

#if defined(NOVA_WITH_LLAMACPP)
    auto session = std::make_shared<Session>();
    session->model_path = path;
    session->threads = threads > 0 ? threads : 1;
    session->threads_batch = prefill_threads > 0 ? prefill_threads : session->threads;
    session->context_tokens = context_tokens > 0 ? context_tokens : 2048;
    session->batch_size = batch_size > 0 ? batch_size : 128;

    llama_backend_init();

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;  // CPU-only: предсказуемо для мобильных устройств
    model_params.load_mode = session->use_mmap ? LLAMA_LOAD_MODE_MMAP : LLAMA_LOAD_MODE_NONE;

    session->model = llama_model_load_from_file(session->model_path.c_str(), model_params);
    if (session->model == nullptr) {
        throw_illegal_state(env, "LlamaCppEngine: не удалось загрузить GGUF (проверьте путь и квантование)");
        return 0;
    }

    session->vocab = llama_model_get_vocab(session->model);

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(session->context_tokens);
    ctx_params.n_batch = static_cast<uint32_t>(std::min(session->batch_size, session->context_tokens));
    ctx_params.n_ubatch = static_cast<uint32_t>(std::min(session->micro_batch_size, session->batch_size));
    ctx_params.n_threads = session->threads;
    ctx_params.n_threads_batch = session->threads_batch;
    ctx_params.flash_attn_type = session->flash_attention
        ? LLAMA_FLASH_ATTN_TYPE_ENABLED : LLAMA_FLASH_ATTN_TYPE_AUTO;
    ctx_params.type_k = GGML_TYPE_Q8_0;
    ctx_params.type_v = GGML_TYPE_Q8_0;

    session->ctx = llama_init_from_model(session->model, ctx_params);
    if (session->ctx == nullptr) {
        throw_illegal_state(env, "LlamaCppEngine: не удалось создать контекст (не хватает RAM?)");
        return 0;
    }

    NOVA_LOGW("init ok: %s, threads=%d/%d, ctx=%d, batch=%d, kv_k=%s, kv_v=%s, flash_attn=%s, mmap=%s",
              path.c_str(), session->threads, session->threads_batch, session->context_tokens, session->batch_size,
              session->cache_type_k.c_str(), session->cache_type_v.c_str(),
              session->flash_attention ? "true" : "auto", session->use_mmap ? "true" : "false");
    return register_session(std::move(session));
#else
    NOVA_LOGW("nativeInit вызван в stub-сборке (%s)", path.c_str());
    throw_illegal_state(
        env,
        "LlamaCppEngine: сборка без llama.cpp (NOVA_WITH_LLAMACPP не определён). "
        "Добавьте сабмодуль llama.cpp и пересоберите с -Pnova.enableNative=true");
    return 0;
#endif
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_app_ai_LlamaCppEngine_nativeApplyProfile(
    JNIEnv* env, jobject /* thiz */, jlong handle,
    jint threads, jint prefill_threads, jint batch, jint micro_batch, jint context,
    jint gpu_layers, jboolean flash_attention) {
    auto session = session_from_handle(handle);
    if (session == nullptr) {
        throw_illegal_state(env, "LlamaCppEngine: null handle сессии");
        return -1;
    }
    if (threads < 1 || prefill_threads < 1 || batch < 1 || micro_batch < 1 || micro_batch > batch || context < 128) {
        throw_illegal_state(env, "LlamaCppEngine: некорректный inference profile");
        return -1;
    }
    if (gpu_layers != 0) {
        throw_illegal_state(env, "LlamaCppEngine: GPU layers требуют reload модели с Vulkan backend");
        return -1;
    }
#if defined(NOVA_WITH_LLAMACPP)
    std::lock_guard<std::mutex> guard(session->mu);
    ggml_type type_k;
    ggml_type type_v;
    if (!parse_kv_type(session->cache_type_k, &type_k) ||
        !parse_kv_type(session->cache_type_v, &type_v)) {
        throw_illegal_state(env, "LlamaCppEngine: неизвестный сохранённый KV-cache type");
        return -1;
    }
    if (session->threads == threads && session->threads_batch == prefill_threads &&
        session->batch_size == batch && session->micro_batch_size == micro_batch &&
        session->context_tokens == context &&
        session->flash_attention == (flash_attention == JNI_TRUE)) {
        return 0;
    }
    llama_context_params params = llama_context_default_params();
    params.n_ctx = static_cast<uint32_t>(context);
    params.n_batch = static_cast<uint32_t>(std::min(batch, context));
    params.n_ubatch = static_cast<uint32_t>(std::min(micro_batch, batch));
    params.n_threads = threads;
    params.n_threads_batch = prefill_threads;
    // Preserve the validated K/V cache types selected by nativeApplyKvCache().
    params.type_k = type_k;
    params.type_v = type_v;
    params.flash_attn_type = flash_attention ? LLAMA_FLASH_ATTN_TYPE_ENABLED
                                             : LLAMA_FLASH_ATTN_TYPE_AUTO;
    llama_context* replacement = llama_init_from_model(session->model, params);
    if (replacement == nullptr) {
        throw_illegal_state(env, "LlamaCppEngine: не удалось применить inference profile");
        return -1;
    }
    if (session->ctx != nullptr) llama_free(session->ctx);
    session->ctx = replacement;
    session->threads = threads;
    session->threads_batch = prefill_threads;
    session->batch_size = batch;
    session->micro_batch_size = micro_batch;
    session->context_tokens = context;
    session->flash_attention = flash_attention == JNI_TRUE;
    return 0;
#else
    (void) threads; (void) prefill_threads; (void) batch; (void) micro_batch; (void) context; (void) flash_attention;
    throw_illegal_state(env, "LlamaCppEngine: stub-сборка без llama.cpp");
    return -1;
#endif
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_nova_app_ai_LlamaCppEngine_nativeVulkanAvailable(JNIEnv* /* env */, jobject /* thiz */) {
#if defined(NOVA_WITH_LLAMACPP) && defined(GGML_VULKAN)
    return llama_supports_gpu_offload() ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_FALSE;
#endif
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_nova_app_ai_LlamaCppEngine_nativeFlashAttnSupported(JNIEnv* /* env */, jobject /* thiz */) {
#if defined(NOVA_WITH_LLAMACPP)
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nova_app_ai_LlamaCppEngine_nativeApplyKvCache(
    JNIEnv* env, jobject /* thiz */, jlong handle,
    jstring cache_type_k, jstring cache_type_v,
    jboolean flash_attention, jboolean use_mmap) {
    auto session = session_from_handle(handle);
    if (session == nullptr) {
        throw_illegal_state(env, "LlamaCppEngine: null handle сессии");
        return -1;
    }
    // mmap is a model-load parameter. It cannot be changed after weights are loaded.
    if (use_mmap != JNI_TRUE) {
        throw_illegal_state(env, "LlamaCppEngine: useMmap=false требует reload модели");
        return -2;
    }
#if defined(NOVA_WITH_LLAMACPP)
    const std::string requested_type_k = jstring_to_utf8(env, cache_type_k);
    const std::string requested_type_v = jstring_to_utf8(env, cache_type_v);
    ggml_type parsed_type_k;
    ggml_type parsed_type_v;
    if (!parse_kv_type(requested_type_k, &parsed_type_k) ||
        !parse_kv_type(requested_type_v, &parsed_type_v)) {
        throw_illegal_state(env, "LlamaCppEngine: неизвестный KV-cache type (допустимы f16, q8_0, q4_0)");
        return -1;
    }
    std::lock_guard<std::mutex> guard(session->mu);
    if (session->cache_type_k == requested_type_k &&
        session->cache_type_v == requested_type_v &&
        session->flash_attention == (flash_attention == JNI_TRUE)) {
        return 0;
    }
    llama_context_params params = llama_context_default_params();
    params.n_ctx = static_cast<uint32_t>(session->context_tokens);
    params.n_batch = static_cast<uint32_t>(std::min(session->batch_size, session->context_tokens));
    params.n_ubatch = static_cast<uint32_t>(std::min(session->micro_batch_size, session->batch_size));
    params.n_threads = session->threads;
    params.n_threads_batch = session->threads_batch;
    params.type_k = parsed_type_k;
    params.type_v = parsed_type_v;
    params.flash_attn_type = flash_attention == JNI_TRUE
        ? LLAMA_FLASH_ATTN_TYPE_ENABLED : LLAMA_FLASH_ATTN_TYPE_AUTO;
    llama_context* replacement = llama_init_from_model(session->model, params);
    if (replacement == nullptr) {
        throw_illegal_state(env, "LlamaCppEngine: не удалось применить KV-cache profile");
        return -1;
    }
    if (session->ctx != nullptr) llama_free(session->ctx);
    session->ctx = replacement;
    session->cache_type_k = requested_type_k;
    session->cache_type_v = requested_type_v;
    session->flash_attention = flash_attention == JNI_TRUE;
    return 0;
#else
    (void) cache_type_k; (void) cache_type_v; (void) flash_attention;
    throw_illegal_state(env, "LlamaCppEngine: stub-сборка без llama.cpp");
    return -1;
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_nova_app_ai_LlamaCppEngine_nativeGenerate(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle,
    jstring prompt,
    jint max_tokens,
    jfloat temperature,
    jint top_k,
    jfloat top_p,
    jobject callback) {
    std::shared_ptr<Session> session = session_from_handle(handle);
    if (session == nullptr) {
        throw_illegal_state(env, "LlamaCppEngine: null handle сессии");
        return nullptr;
    }

    const std::string text = jstring_to_utf8(env, prompt);
    std::lock_guard<std::mutex> guard(session->mu);

#if defined(NOVA_WITH_LLAMACPP)
    if (session->model == nullptr || session->ctx == nullptr) {
        throw_illegal_state(env, "LlamaCppEngine: сессия не инициализирована");
        return nullptr;
    }

    if (max_tokens < 1 || max_tokens > 8192 || top_k < 0 ||
        !std::isfinite(temperature) || temperature < 0.0f ||
        !std::isfinite(top_p) || top_p < 0.0f || top_p > 1.0f) {
        throw_illegal_state(env, "LlamaCppEngine: некорректные параметры генерации");
        return nullptr;
    }
    const int context_size = static_cast<int>(llama_n_ctx(session->ctx));
    session->cancel_generation.store(false);
    jclass callback_class = callback == nullptr ? nullptr : env->GetObjectClass(callback);
    jmethodID on_token = callback_class == nullptr
        ? nullptr : env->GetMethodID(callback_class, "onToken", "(Ljava/lang/String;)V");

    // ChatViewModel передаёт всю историю целиком, поэтому старое состояние
    // KV-cache нужно сбрасывать перед каждым новым сообщением.
    llama_memory_clear(llama_get_memory(session->ctx), true);
    const bool add_special = true;
    const bool parse_special = true;

    int n_prompt = -llama_tokenize(
        session->vocab, text.c_str(), static_cast<int32_t>(text.size()),
        nullptr, 0, add_special, parse_special);
    if (n_prompt <= 0) {
        throw_illegal_state(env, "LlamaCppEngine: токенизация промпта вернула 0 токенов");
        return nullptr;
    }

    // Reject oversized prompts before allocating their token buffer.
    if (n_prompt >= context_size) {
        const std::string message = "LlamaCppEngine: prompt занял " + std::to_string(n_prompt) +
            " токенов при n_ctx=" + std::to_string(context_size) + "; сократите историю/контекст";
        throw_illegal_state(env, message.c_str());
        return nullptr;
    }
    std::vector<llama_token> tokens(static_cast<size_t>(n_prompt));
    if (llama_tokenize(session->vocab, text.c_str(), static_cast<int32_t>(text.size()),
                       tokens.data(), n_prompt, add_special, parse_special) < 0) {
        throw_illegal_state(env, "LlamaCppEngine: не удалось токенизировать промпт");
        return nullptr;
    }
    // Keep at least one position for generation and never send more decoded
    // tokens than the context can hold (the old loop could overrun n_ctx).
    const int generation_limit = std::min(max_tokens, context_size - n_prompt);
    if (generation_limit <= 0) {
        throw_illegal_state(env, "LlamaCppEngine: в контексте не осталось места для ответа");
        return nullptr;
    }

    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (sampler == nullptr) {
        throw_illegal_state(env, "LlamaCppEngine: не удалось создать sampler");
        return nullptr;
    }
    if (top_k > 0) {
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(top_k));
    }
    if (top_p > 0.0f && top_p < 1.0f) {
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(top_p, 1));
    }
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature > 0.0f ? temperature : 0.8f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    output.reserve(static_cast<size_t>(generation_limit) * 4);

    const auto prefill_started = std::chrono::steady_clock::now();
    // Bound each submitted chunk by both n_batch and n_ubatch. Positions,
    // sequence membership and logits selection are explicit for every token.
    const int prefill_chunk_size = std::max(
        1, std::min({session->micro_batch_size, session->batch_size, context_size}));
    int prefilled = 0;
    for (int offset = 0; offset < n_prompt; offset += prefill_chunk_size) {
        if (session->cancel_generation.load()) break;
        const int count = std::min(prefill_chunk_size, n_prompt - offset);
        const bool final_chunk = offset + count == n_prompt;
        llama_batch prefill_batch = make_single_sequence_batch(
            tokens.data() + offset, count, offset, final_chunk ? count - 1 : -1);
        if (prefill_batch.n_tokens == 0) {
            llama_sampler_free(sampler);
            throw_illegal_state(env, "LlamaCppEngine: не удалось выделить prefill batch");
            return nullptr;
        }
        const int decode_status = llama_decode(session->ctx, prefill_batch);
        llama_batch_free(prefill_batch);
        if (decode_status != 0) {
            llama_sampler_free(sampler);
            const std::string message = "LlamaCppEngine: prefill llama_decode завершился с кодом " +
                std::to_string(decode_status) + " (offset=" + std::to_string(offset) +
                ", chunk_tokens=" + std::to_string(count) +
                ", prompt_tokens=" + std::to_string(n_prompt) +
                ", n_batch=" + std::to_string(session->batch_size) +
                ", n_ubatch=" + std::to_string(session->micro_batch_size) +
                ", n_ctx=" + std::to_string(context_size) + ")";
            NOVA_LOGW("%s", message.c_str());
            throw_illegal_state(env, message.c_str());
            return nullptr;
        }
        prefilled += count;
    }
    const auto prefill_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now() - prefill_started).count();
    NOVA_LOGW("prefill complete: prompt_tokens=%d, chunk=%d, ms=%lld, threads=%d/%d",
              prefilled, prefill_chunk_size, static_cast<long long>(prefill_ms),
              session->threads, session->threads_batch);

    if (prefilled != n_prompt) {
        llama_sampler_free(sampler);
        return utf8_to_jstring(env, output);
    }

    // Prefill has produced logits only for the final prompt token. Each
    // sampled token is then decoded at its explicit next position.
    bool has_pending_token = false;
    llama_token pending_token = 0;
    int decoded = 0;
    std::vector<char> piece(256);
    while (decoded < generation_limit && !session->cancel_generation.load()) {
        if (has_pending_token) {
            llama_batch decode_batch = make_single_sequence_batch(
                &pending_token, 1, n_prompt + decoded - 1, 0);
            if (decode_batch.n_tokens == 0) {
                llama_sampler_free(sampler);
                throw_illegal_state(env, "LlamaCppEngine: не удалось выделить decode batch");
                return nullptr;
            }
            const int decode_status = llama_decode(session->ctx, decode_batch);
            llama_batch_free(decode_batch);
            if (decode_status != 0) {
                llama_sampler_free(sampler);
                const std::string message = "LlamaCppEngine: decode завершился с кодом " +
                    std::to_string(decode_status) + " на шаге " + std::to_string(decoded) +
                    " (prompt_tokens=" + std::to_string(n_prompt) +
                    ", n_ctx=" + std::to_string(context_size) + ")";
                NOVA_LOGW("%s", message.c_str());
                throw_illegal_state(env, message.c_str());
                return nullptr;
            }
        }

        llama_token id = llama_sampler_sample(sampler, session->ctx, -1);
        if (llama_vocab_is_eog(session->vocab, id)) {
            break;
        }

        int piece_len = llama_token_to_piece(
            session->vocab, id, piece.data(), static_cast<int32_t>(piece.size()), 0, true);
        if (piece_len < 0) {
            const size_t required = static_cast<size_t>(-static_cast<int64_t>(piece_len));
            if (required == 0 || required > 1024 * 1024) {
                llama_sampler_free(sampler);
                throw_illegal_state(env, "LlamaCppEngine: некорректный размер token piece");
                return nullptr;
            }
            piece.resize(required);
            piece_len = llama_token_to_piece(
                session->vocab, id, piece.data(), static_cast<int32_t>(piece.size()), 0, true);
        }
        if (piece_len < 0) {
            llama_sampler_free(sampler);
            throw_illegal_state(env, "LlamaCppEngine: token piece не помещается в динамический буфер");
            return nullptr;
        }
        if (piece_len > 0) {
            output.append(piece.data(), static_cast<size_t>(piece_len));
            if (on_token != nullptr) {
                jstring token = utf8_to_jstring(env, std::string(piece.data(), static_cast<size_t>(piece_len)));
                if (token != nullptr) {
                    env->CallVoidMethod(callback, on_token, token);
                    env->DeleteLocalRef(token);
                }
                if (env->ExceptionCheck()) break;
            }
        }

        pending_token = id;
        has_pending_token = true;
        ++decoded;
    }

    llama_sampler_free(sampler);
    return utf8_to_jstring(env, output);
#else
    (void) text;
    (void) max_tokens;
    (void) temperature;
    (void) top_k;
    (void) top_p;
    throw_illegal_state(env, "LlamaCppEngine: stub-сборка без llama.cpp — генерация недоступна");
    return nullptr;
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_com_nova_app_ai_LlamaCppEngine_nativeCancel(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle) {
    std::shared_ptr<Session> session = session_from_handle(handle);
    if (session != nullptr) session->cancel_generation.store(true);
}

extern "C" JNIEXPORT void JNICALL
Java_com_nova_app_ai_LlamaCppEngine_nativeFree(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle) {
    std::shared_ptr<Session> session = remove_session(handle);
    if (session == nullptr) {
        return;
    }
    // Удаление из реестра запрещает новые вызовы; shared_ptr держит сессию живой
    // до завершения уже начавшегося nativeGenerate. Unlock происходит до деструктора.
    std::lock_guard<std::mutex> guard(session->mu);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_nova_app_ai_LlamaCppEngine_nativeBuildInfoNative(
    JNIEnv* env,
    jobject /* thiz */) {
#if defined(NOVA_WITH_LLAMACPP)
    // Единственное место, зависящее от версии llama.cpp: если функция переименована
    // в вашей ревизии — замените строку ниже на свою.
    return utf8_to_jstring(env, std::string("llama.cpp ") + llama_print_system_info());
#else
    return utf8_to_jstring(env, "stub (llama.cpp не подключён)");
#endif
}

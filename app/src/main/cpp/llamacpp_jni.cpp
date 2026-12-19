// JNI-мост между Kotlin-классом com.nova.app.ai.LlamaCppEngine и llama.cpp.
//
// Имена символов строятся по правилам JNI: Java_<пакет с '_'>_<Класс>_<метод>.
// Переименование пакета, класса или Kotlin-метода ломает линковку
// (UnsatisfiedLinkError на System.loadLibrary).
//
// Сборка ведётся в двух режимах:
//   NOVA_WITH_LLAMACPP=1 — реальный инференс (нужен сабмодуль llama.cpp);
//   без define          — stub: символы экспортируются, nativeInit бросает
//                         IllegalStateException, Kotlin откатывается на LocalAiEngine.

#include <jni.h>
#include <android/log.h>

#include <cstdint>
#include <atomic>
#include <algorithm>
#include <mutex>
#include <string>
#include <vector>

#if defined(NOVA_WITH_LLAMACPP)
#include "llama.h"
#endif

#define NOVA_LOG_TAG "NovaLlamaJni"
#define NOVA_LOGW(...) __android_log_print(ANDROID_LOG_WARN, NOVA_LOG_TAG, __VA_ARGS__)

namespace {

/**
 * Нативная сессия: модель, контекст и мьютекс.
 * Указатель на неё передаётся в Kotlin как jlong (handle).
 */
struct Session {
    std::string model_path;
    int threads = 1;
    int context_tokens = 2048;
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

std::string jstring_to_utf8(JNIEnv* env, jstring value) {
    if (value == nullptr) {
        return {};
    }
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) {
        return {};
    }
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

jstring utf8_to_jstring(JNIEnv* env, const std::string& value) {
    // TODO: NewStringUTF ожидает modified UTF-8 — для эмодзи (4 байта) надёжнее
    // возвращать jbyteArray и декодировать в Kotlin через String(bytes, UTF_8).
    return env->NewStringUTF(value.c_str());
}

void throw_illegal_state(JNIEnv* env, const char* message) {
    jclass clazz = env->FindClass("java/lang/IllegalStateException");
    if (clazz != nullptr) {
        env->ThrowNew(clazz, message);
        env->DeleteLocalRef(clazz);
    }
}

Session* session_from_handle(jlong handle) {
    return reinterpret_cast<Session*>(static_cast<intptr_t>(handle));
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_nova_app_ai_LlamaCppEngine_nativeInit(
    JNIEnv* env,
    jobject /* thiz */,
    jstring model_path,
    jint threads,
    jint context_tokens) {
    const std::string path = jstring_to_utf8(env, model_path);
    if (path.empty()) {
        throw_illegal_state(env, "LlamaCppEngine: пустой путь к GGUF");
        return 0;
    }

#if defined(NOVA_WITH_LLAMACPP)
    auto* session = new Session();
    session->model_path = path;
    session->threads = threads > 0 ? threads : 1;
    session->context_tokens = context_tokens > 0 ? context_tokens : 2048;

    llama_backend_init();

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;  // CPU-only: предсказуемо для мобильных устройств

    session->model = llama_model_load_from_file(session->model_path.c_str(), model_params);
    if (session->model == nullptr) {
        delete session;
        throw_illegal_state(env, "LlamaCppEngine: не удалось загрузить GGUF (проверьте путь и квантование)");
        return 0;
    }

    session->vocab = llama_model_get_vocab(session->model);

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(session->context_tokens);
    ctx_params.n_threads = session->threads;
    ctx_params.n_threads_batch = session->threads;

    session->ctx = llama_init_from_model(session->model, ctx_params);
    if (session->ctx == nullptr) {
        delete session;
        throw_illegal_state(env, "LlamaCppEngine: не удалось создать контекст (не хватает RAM?)");
        return 0;
    }

    NOVA_LOGW("init ok: %s, threads=%d, ctx=%d", path.c_str(), session->threads, session->context_tokens);
    return static_cast<jlong>(reinterpret_cast<intptr_t>(session));
#else
    NOVA_LOGW("nativeInit вызван в stub-сборке (%s)", path.c_str());
    throw_illegal_state(
        env,
        "LlamaCppEngine: сборка без llama.cpp (NOVA_WITH_LLAMACPP не определён). "
        "Добавьте сабмодуль llama.cpp и пересоберите с -Pnova.enableNative=true");
    return 0;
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
    Session* session = session_from_handle(handle);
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

    std::vector<llama_token> tokens(static_cast<size_t>(n_prompt));
    if (llama_tokenize(session->vocab, text.c_str(), static_cast<int32_t>(text.size()),
                       tokens.data(), n_prompt, add_special, parse_special) < 0) {
        throw_illegal_state(env, "LlamaCppEngine: не удалось токенизировать промпт");
        return nullptr;
    }

    const int context_size = static_cast<int>(llama_n_ctx(session->ctx));
    if (n_prompt >= context_size) {
        const std::string message = "LlamaCppEngine: prompt занял " + std::to_string(n_prompt) +
            " токенов при n_ctx=" + std::to_string(context_size) + "; сократите историю/контекст";
        throw_illegal_state(env, message.c_str());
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
    output.reserve(static_cast<size_t>(max_tokens) * 4);

    llama_batch batch = llama_batch_get_one(tokens.data(), static_cast<int32_t>(tokens.size()));
    int decoded = 0;
    while (decoded < generation_limit && !session->cancel_generation.load()) {
        const int decode_status = llama_decode(session->ctx, batch);
        if (decode_status != 0) {
            llama_sampler_free(sampler);
            const std::string message = "LlamaCppEngine: llama_decode завершился с кодом " +
                std::to_string(decode_status) + " на шаге " + std::to_string(decoded) +
                " (prompt_tokens=" + std::to_string(n_prompt) +
                ", n_ctx=" + std::to_string(context_size) + ")";
            NOVA_LOGW("%s", message.c_str());
            throw_illegal_state(env, message.c_str());
            return nullptr;
        }

        llama_token id = llama_sampler_sample(sampler, session->ctx, -1);
        if (llama_vocab_is_eog(session->vocab, id)) {
            break;
        }

        char piece[256];
        const int piece_len = llama_token_to_piece(
            session->vocab, id, piece, static_cast<int32_t>(sizeof(piece)), 0, true);
        if (piece_len > 0) {
            output.append(piece, static_cast<size_t>(piece_len));
            if (on_token != nullptr) {
                jstring token = utf8_to_jstring(env, std::string(piece, static_cast<size_t>(piece_len)));
                if (token != nullptr) {
                    env->CallVoidMethod(callback, on_token, token);
                    env->DeleteLocalRef(token);
                }
                if (env->ExceptionCheck()) break;
            }
        }

        batch = llama_batch_get_one(&id, 1);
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
    Session* session = session_from_handle(handle);
    if (session != nullptr) session->cancel_generation.store(true);
}

extern "C" JNIEXPORT void JNICALL
Java_com_nova_app_ai_LlamaCppEngine_nativeFree(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle) {
    Session* session = session_from_handle(handle);
    if (session == nullptr) {
        return;
    }
    std::lock_guard<std::mutex> guard(session->mu);
    delete session;  // деструктор освобождает ctx и model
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

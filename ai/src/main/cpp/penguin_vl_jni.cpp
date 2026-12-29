#include <jni.h>

#include <android/log.h>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <mutex>
#include <memory>
#include <sstream>
#include <stdexcept>
#include <string>
#include <unordered_map>
#include <vector>

#include "libchatllm.h"

namespace {

constexpr const char* kTag = "PenguinVlNative";

struct CallbackState {
    std::mutex mutex;
    std::condition_variable condition;
    std::string output;
    bool ended = false;
};

std::mutex callback_registry_mutex;
std::unordered_map<const CallbackState*, std::shared_ptr<CallbackState>> callback_registry;

void register_callback_state(const std::shared_ptr<CallbackState>& state) {
    std::lock_guard<std::mutex> lock(callback_registry_mutex);
    callback_registry.emplace(state.get(), state);
}

std::shared_ptr<CallbackState> find_callback_state(const CallbackState* key) {
    std::lock_guard<std::mutex> lock(callback_registry_mutex);
    const auto it = callback_registry.find(key);
    return it == callback_registry.end() ? nullptr : it->second;
}

void unregister_callback_state(const CallbackState* key) {
    std::lock_guard<std::mutex> lock(callback_registry_mutex);
    callback_registry.erase(key);
}

std::string base64_encode(const std::string& input) {
    static constexpr char kAlphabet[] =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    std::string output;
    output.reserve(((input.size() + 2) / 3) * 4);

    std::size_t offset = 0;
    while (offset + 3 <= input.size()) {
        const std::uint32_t value =
            (static_cast<unsigned char>(input[offset]) << 16) |
            (static_cast<unsigned char>(input[offset + 1]) << 8) |
            static_cast<unsigned char>(input[offset + 2]);
        output.push_back(kAlphabet[(value >> 18) & 0x3F]);
        output.push_back(kAlphabet[(value >> 12) & 0x3F]);
        output.push_back(kAlphabet[(value >> 6) & 0x3F]);
        output.push_back(kAlphabet[value & 0x3F]);
        offset += 3;
    }

    const std::size_t remaining = input.size() - offset;
    if (remaining == 1) {
        const std::uint32_t value = static_cast<unsigned char>(input[offset]) << 16;
        output.push_back(kAlphabet[(value >> 18) & 0x3F]);
        output.push_back(kAlphabet[(value >> 12) & 0x3F]);
        output.append("==");
    } else if (remaining == 2) {
        const std::uint32_t value =
            (static_cast<unsigned char>(input[offset]) << 16) |
            (static_cast<unsigned char>(input[offset + 1]) << 8);
        output.push_back(kAlphabet[(value >> 18) & 0x3F]);
        output.push_back(kAlphabet[(value >> 12) & 0x3F]);
        output.push_back(kAlphabet[(value >> 6) & 0x3F]);
        output.push_back('=');
    }
    return output;
}

void append_print(void* user_data, int print_type, const char* utf8_str) {
    auto* key = static_cast<CallbackState*>(user_data);
    const auto state = find_callback_state(key);
    if (state == nullptr) {
        return;
    }
    if (print_type == PRINT_EVT_ASYNC_COMPLETED) {
        std::lock_guard<std::mutex> lock(state->mutex);
        state->ended = true;
        state->condition.notify_all();
        return;
    }
    if (print_type != PRINT_CHAT_CHUNK || utf8_str == nullptr) {
        return;
    }
    std::lock_guard<std::mutex> lock(state->mutex);
    state->output.append(utf8_str);
}

void append_end(void* user_data) {
    __android_log_print(
        ANDROID_LOG_DEBUG,
        kTag,
        "chatllm generation stream ended"
    );
}

std::string to_string(JNIEnv* env, jstring value) {
    if (value == nullptr) {
        return {};
    }
    const char* utf8 = env->GetStringUTFChars(value, nullptr);
    if (utf8 == nullptr) {
        return {};
    }
    std::string result(utf8);
    env->ReleaseStringUTFChars(value, utf8);
    return result;
}

std::string to_bytes(JNIEnv* env, jbyteArray value) {
    if (value == nullptr) {
        return {};
    }
    const jsize length = env->GetArrayLength(value);
    if (length <= 0) {
        return {};
    }
    std::vector<jbyte> bytes(static_cast<std::size_t>(length));
    env->GetByteArrayRegion(value, 0, length, bytes.data());
    if (env->ExceptionCheck()) {
        throw std::runtime_error("Cannot copy chart image bytes from JNI");
    }
    return std::string(
        reinterpret_cast<const char*>(bytes.data()),
        static_cast<std::size_t>(length)
    );
}

bool wait_for_callback(
    CallbackState& state,
    std::chrono::milliseconds timeout,
    const char* phase
) {
    std::unique_lock<std::mutex> lock(state.mutex);
    const bool completed = state.condition.wait_for(
        lock,
        timeout,
        [&state] { return state.ended; }
    );
    if (!completed) {
        __android_log_print(
            ANDROID_LOG_WARN,
            kTag,
            "Penguin-VL %s timed out after %lldms",
            phase,
            static_cast<long long>(timeout.count())
        );
    }
    return completed;
}

void log_native_error(const char* phase, const std::exception& error) {
    __android_log_print(
        ANDROID_LOG_ERROR,
        kTag,
        "Penguin-VL phase=%s error=%s",
        phase,
        error.what()
    );
}

void throw_java_exception(JNIEnv* env, const std::string& message) {
    jclass exception = env->FindClass("java/lang/IllegalStateException");
    if (exception != nullptr) {
        env->ThrowNew(exception, message.c_str());
    }
}

} // namespace

extern "C"
JNIEXPORT jstring JNICALL
Java_com_penguinaitrader_ai_PenguinVlNative_analyze(
    JNIEnv* env,
    jobject,
    jstring model_path,
    jbyteArray image_bytes,
    jstring prompt
) {
    const auto started = std::chrono::steady_clock::now();
    try {
        const std::string model = to_string(env, model_path);
        const std::string image = to_bytes(env, image_bytes);
        const std::string instruction = to_string(env, prompt);
        if (model.empty() || image.empty() || instruction.empty()) {
            throw std::runtime_error("Model path, chart image bytes and prompt are required");
        }

        const std::string encoded_image = base64_encode(image);
        auto state = std::make_shared<CallbackState>();
        register_callback_state(state);
        __android_log_print(
            ANDROID_LOG_INFO,
            kTag,
            "Starting multimodal Penguin-VL inference: model=%s imageBytes=%zu promptBytes=%zu",
            model.c_str(),
            image.size(),
            instruction.size()
        );

        chatllm_obj* object = chatllm_create();
        if (object == nullptr) {
            throw std::runtime_error("chatllm.cpp object creation failed");
        }

        chatllm_append_param(object, "--model");
        chatllm_append_param(object, model.c_str());
        chatllm_append_param(object, "--threads");
        chatllm_append_param(object, "4");
        chatllm_append_param(object, "--max_context_length");
        chatllm_append_param(object, "2048");
        chatllm_append_param(object, "--max_new_tokens");
        chatllm_append_param(object, "96");
        chatllm_append_param(object, "--temp");
        chatllm_append_param(object, "0.05");
        chatllm_append_param(object, "--top_p");
        chatllm_append_param(object, "0.9");
        chatllm_append_param(object, "--max_length");
        chatllm_append_param(object, "4096");
        chatllm_append_param(object, "+single_turn");
        chatllm_append_param(object, "--log_level");
        chatllm_append_param(object, "2");

        if (chatllm_async_start(object, append_print, append_end, state.get()) != 0) {
            unregister_callback_state(state.get());
            chatllm_destroy(object);
            throw std::runtime_error("chatllm.cpp failed to load the Penguin-VL model");
        }
        if (!wait_for_callback(*state, std::chrono::seconds(300), "model load")) {
            __android_log_print(
                ANDROID_LOG_ERROR,
                kTag,
                "Penguin-VL model load did not report async completion"
            );
            throw std::runtime_error("Penguin-VL model load timed out after 300 seconds");
        }
        unregister_callback_state(state.get());
        if (chatllm_get_async_result_int(object) != 0) {
            chatllm_destroy(object);
            throw std::runtime_error("chatllm.cpp failed to initialize Penguin-VL");
        }

        __android_log_print(
            ANDROID_LOG_INFO,
            kTag,
            "Penguin-VL model load completed"
        );
        chatllm_set_gen_max_tokens(object, 96);
        chatllm_multimedia_msg_prepare(object);
        __android_log_print(
            ANDROID_LOG_INFO,
            kTag,
            "Passing chart image directly to chatllm multimedia message"
        );
        if (chatllm_multimedia_msg_append(object, "image", encoded_image.c_str()) != 0) {
            chatllm_destroy(object);
            throw std::runtime_error("chatllm.cpp rejected the chart image");
        }
        if (chatllm_multimedia_msg_append(object, "text", instruction.c_str()) != 0) {
            chatllm_destroy(object);
            throw std::runtime_error("chatllm.cpp rejected the analysis prompt");
        }

        {
            std::lock_guard<std::mutex> lock(state->mutex);
            state->ended = false;
            state->output.clear();
        }
        register_callback_state(state);
        if (chatllm_async_user_input_multimedia_msg(object) != 0) {
            unregister_callback_state(state.get());
            chatllm_destroy(object);
            throw std::runtime_error("Penguin-VL rejected the multimodal inference request");
        }
        if (!wait_for_callback(*state, std::chrono::seconds(300), "generation")) {
            chatllm_abort_generation(object);
            throw std::runtime_error("Penguin-VL generation timed out after 300 seconds");
        }
        const int result = chatllm_get_async_result_int(object);
        if (result != 0) {
            chatllm_destroy(object);
            throw std::runtime_error(
                "Penguin-VL generation failed: asyncResult=" + std::to_string(result)
            );
        }

        std::string output;
        {
            std::lock_guard<std::mutex> lock(state->mutex);
            output = state->output;
        }
        unregister_callback_state(state.get());
        chatllm_destroy(object);

        __android_log_print(
            ANDROID_LOG_INFO,
            kTag,
            "Penguin-VL multimodal inference completed in %lldms with %zu output bytes",
            static_cast<long long>(
                std::chrono::duration_cast<std::chrono::milliseconds>(
                    std::chrono::steady_clock::now() - started
                ).count()
            ),
            output.size()
        );
        return env->NewStringUTF(output.c_str());
    } catch (const std::exception& error) {
        log_native_error("jni", error);
        throw_java_exception(env, error.what());
        return nullptr;
    } catch (...) {
        const std::string message = "Unknown native exception during Penguin-VL inference";
        log_native_error("jni", std::runtime_error(message));
        throw_java_exception(env, message);
        return nullptr;
    }
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_penguinaitrader_ai_PenguinVlNative_runtimeDiagnostics(
    JNIEnv* env,
    jobject
) {
    const std::string diagnostics =
        "{\"runtime\":\"chatllm.cpp\",\"abi\":\"arm64-v8a\",\"model\":\"Penguin-VL-2B\","
        "\"vision_encoder\":\"chatllm.cpp Penguin vit\",\"tokenizer\":\"chatllm.cpp\","
        "\"jni\":\"loaded\",\"native_library\":\"libpenguin_vl_jni.so\"}";
    return env->NewStringUTF(diagnostics.c_str());
}

#include <jni.h>

#include <android/log.h>
#include <cstdint>
#include <fstream>
#include <mutex>
#include <sstream>
#include <stdexcept>
#include <string>
#include <vector>

#include "libchatllm.h"

namespace {

constexpr const char* kTag = "PenguinVlNative";

struct CallbackState {
    std::mutex mutex;
    std::string output;
    bool ended = false;
};

std::string read_file(const std::string& path) {
    std::ifstream input(path, std::ios::binary);
    if (!input) {
        throw std::runtime_error("Cannot open model or image file: " + path);
    }
    return std::string(
        (std::istreambuf_iterator<char>(input)),
        std::istreambuf_iterator<char>()
    );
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
    auto* state = static_cast<CallbackState*>(user_data);
    if (print_type != PRINT_CHAT_CHUNK || utf8_str == nullptr) {
        return;
    }
    std::lock_guard<std::mutex> lock(state->mutex);
    state->output.append(utf8_str);
}

void append_end(void* user_data) {
    auto* state = static_cast<CallbackState*>(user_data);
    std::lock_guard<std::mutex> lock(state->mutex);
    state->ended = true;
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
    jstring image_path,
    jstring prompt
) {
    try {
        const std::string model = to_string(env, model_path);
        const std::string image = to_string(env, image_path);
        const std::string instruction = to_string(env, prompt);
        if (model.empty() || image.empty() || instruction.empty()) {
            throw std::runtime_error("Model path, image path and prompt are required");
        }

        const std::string encoded_image = base64_encode(read_file(image));
        CallbackState state;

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
        chatllm_append_param(object, "+single_turn");
        chatllm_append_param(object, "--log_level");
        chatllm_append_param(object, "2");

        if (chatllm_start(object, append_print, append_end, &state) != 0) {
            chatllm_destroy(object);
            throw std::runtime_error("chatllm.cpp failed to load the Penguin-VL model");
        }

        chatllm_set_gen_max_tokens(object, 96);
        chatllm_multimedia_msg_prepare(object);
        if (chatllm_multimedia_msg_append(object, "image", encoded_image.c_str()) != 0) {
            chatllm_destroy(object);
            throw std::runtime_error("chatllm.cpp rejected the chart image");
        }
        if (chatllm_multimedia_msg_append(object, "text", instruction.c_str()) != 0) {
            chatllm_destroy(object);
            throw std::runtime_error("chatllm.cpp rejected the analysis prompt");
        }

        const int result = chatllm_user_input_multimedia_msg(object);
        {
            std::lock_guard<std::mutex> lock(state.mutex);
            if (result != 0 || !state.ended) {
                chatllm_destroy(object);
                throw std::runtime_error("Penguin-VL generation did not complete");
            }
        }

        std::string output;
        {
            std::lock_guard<std::mutex> lock(state.mutex);
            output = state.output;
        }
        chatllm_destroy(object);

        __android_log_print(
            ANDROID_LOG_INFO,
            kTag,
            "Penguin-VL completed with %zu output bytes",
            output.size()
        );
        return env->NewStringUTF(output.c_str());
    } catch (const std::exception& error) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "%s", error.what());
        throw_java_exception(env, error.what());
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

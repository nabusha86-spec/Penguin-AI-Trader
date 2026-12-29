cmake_minimum_required(VERSION 3.22)
project(PenguinVlNative LANGUAGES C CXX)

set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH "armv8-a+fp16" CACHE STRING "" FORCE)

add_subdirectory(chatllm EXCLUDE_FROM_ALL)

add_library(penguin_vl_jni SHARED penguin_vl_jni.cpp)
target_compile_features(penguin_vl_jni PRIVATE cxx_std_20)
target_include_directories(penguin_vl_jni PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/chatllm/bindings
    ${CMAKE_CURRENT_SOURCE_DIR}/chatllm/src
)
target_link_libraries(penguin_vl_jni PRIVATE libchatllm log)

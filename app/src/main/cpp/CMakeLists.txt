cmake_minimum_required(VERSION 3.22.1)
project(pocketllm_jni LANGUAGES C CXX)

# Keep option() calls from overriding the values we set below.
cmake_policy(SET CMP0077 NEW)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# app/src/main/cpp -> app -> main -> src -> app -> project root -> third_party/llama.cpp
set(LLAMA_SRC "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/llama.cpp")

# ---------------------------------------------------------------------------
# llama.cpp / ggml configuration (llama.cpp 1.2.0-dev / ggml 1.3.0)
# ---------------------------------------------------------------------------

# Shared libraries are required so the CPU backend can be built as dynamically
# loaded ggml backend modules (GGML_BACKEND_DL).
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)

# Build one ggml-cpu backend module per instruction-set level (ARMv8.0,
# ARMv8.2+dotprod/fp16, ARMv8.6+i8mm, ARMv9.0, ARMv9.2) plus the x86_64
# variants. ggml picks the best scoring module for the current CPU at runtime,
# so a single APK runs optimized code on every device without native crashes.
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)

# Runtime weight repacking (Q4_0 -> Q4_0_4_4/8_8) for faster prompt prefill.
set(GGML_CPU_REPACK ON CACHE BOOL "" FORCE)

# KleidiAI is fetched from the network at configure time; keep it disabled so
# the NDK build stays fully offline/hermetic. All ARM SIMD variants above are
# still built.
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)

# Never use OpenMP on Android: the ggml threadpool is more predictable and
# avoids shipping an extra shared runtime.
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)

# Do not tune for the build host; runtime dispatch handles the target device.
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)

# Avoid the llamafile sgemm/memory dependency on Android.
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)

# We use llama.h + our own JNI/prompt layer directly. Disabling common avoids
# pulling in httplib/jinja/nlohmann and makes the NDK build much faster.
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD OFF CACHE BOOL "" FORCE)
set(LLAMA_TOOLS_INSTALL OFF CACHE BOOL "" FORCE)
set(LLAMA_CONNECT OFF CACHE BOOL "" FORCE)
set(LLAMA_LLGUIDANCE OFF CACHE BOOL "" FORCE)
set(LLAMA_SUBPROCESS OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)

add_subdirectory(${LLAMA_SRC} ${CMAKE_BINARY_DIR}/llama.cpp)

# With GGML_BACKEND_DL the CPU backend modules are MODULE libraries whose
# default output directory is ${CMAKE_BINARY_DIR}/bin (llama.cpp's run-time
# output directory). Android Gradle packages the shared libraries produced in
# ${CMAKE_LIBRARY_OUTPUT_DIRECTORY}, so redirect every backend module there to
# ensure libggml-cpu-<variant>.so ends up inside the APK next to
# libpocketllm_jni.so.
if (ANDROID AND CMAKE_LIBRARY_OUTPUT_DIRECTORY)
    set(_pocketllm_backend_targets "")
    foreach (_dir "${LLAMA_SRC}/ggml/src" "${LLAMA_SRC}/ggml/src/ggml-cpu")
        get_property(_dir_targets DIRECTORY "${_dir}" PROPERTY BUILDSYSTEM_TARGETS)
        list(APPEND _pocketllm_backend_targets ${_dir_targets})
    endforeach()
    foreach (_target IN LISTS _pocketllm_backend_targets)
        if (_target MATCHES "^ggml-cpu")
            get_target_property(_target_type ${_target} TYPE)
            if (_target_type STREQUAL "MODULE_LIBRARY")
                set_target_properties(${_target} PROPERTIES
                    LIBRARY_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}")
            endif()
        endif()
    endforeach()
endif()

# ---------------------------------------------------------------------------
# JNI bridge
# ---------------------------------------------------------------------------

add_library(pocketllm_jni SHARED pocketllm_jni.cpp)

target_include_directories(pocketllm_jni PRIVATE
    "${LLAMA_SRC}/include"
    "${LLAMA_SRC}/ggml/include"
)

target_link_libraries(pocketllm_jni PRIVATE llama ggml android log)

target_compile_options(pocketllm_jni PRIVATE -O3 -fvisibility=hidden)

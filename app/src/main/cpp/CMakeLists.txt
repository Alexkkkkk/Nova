cmake_minimum_required(VERSION 3.22.1)

project(nova_llamacpp LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# llama.cpp подключается как сабмодуль. Native CMake должен падать, а не выпускать
# APK с библиотекой-заглушкой, если сабмодуль не инициализирован.
set(NOVA_LLAMACPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp")
if(NOT EXISTS "${NOVA_LLAMACPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR
        "Nova native inference requires the llama.cpp submodule. Run: "
        "git submodule update --init --recursive")
endif()

find_library(NOVA_LOG_LIBRARY log)

add_library(nova_llamacpp SHARED llamacpp_jni.cpp)
target_link_libraries(nova_llamacpp PRIVATE ${NOVA_LOG_LIBRARY})

message(STATUS "Nova: подключаю llama.cpp из ${NOVA_LLAMACPP_DIR}")

# Keep the native build-info deterministic even when CI checks out this submodule
# shallowly. The superproject gitlink is expected to point to this exact revision.
set(NOVA_EXPECTED_LLAMA_COMMIT "46eb1742db6d2caec1bfa848c5702b1bdcc815e5")
execute_process(
    COMMAND git -C "${NOVA_LLAMACPP_DIR}" rev-parse HEAD
    OUTPUT_VARIABLE NOVA_LLAMA_COMMIT
    OUTPUT_STRIP_TRAILING_WHITESPACE
    RESULT_VARIABLE NOVA_LLAMA_GIT_RESULT
)
if(NOT NOVA_LLAMA_GIT_RESULT EQUAL 0 OR NOT NOVA_LLAMA_COMMIT STREQUAL NOVA_EXPECTED_LLAMA_COMMIT)
    message(FATAL_ERROR
        "Unexpected llama.cpp revision '${NOVA_LLAMA_COMMIT}'. Expected ${NOVA_EXPECTED_LLAMA_COMMIT}.")
endif()
set(LLAMA_BUILD_NUMBER 12604 CACHE STRING "Pinned Nova llama.cpp build number" FORCE)
set(LLAMA_BUILD_COMMIT "46eb1742db" CACHE STRING "Pinned Nova llama.cpp commit" FORCE)

# Отключаем лишнее, чтобы не собирать тесты, сервер и примеры на телефоне.
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(LLAMA_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)

# Vulkan is deliberately opt-in. llama.cpp's Vulkan backend requires the Vulkan
# SDK (glslc and SPIR-V headers) at build time; the Android NDK alone does not
# provide those host shader tools. Enable with -DNOVA_ENABLE_VULKAN=ON only in
# an environment that supplies a compatible Vulkan SDK/toolchain.
option(NOVA_ENABLE_VULKAN "Enable Vulkan GPU offload" OFF)
if(NOVA_ENABLE_VULKAN)
    set(GGML_VULKAN ON CACHE BOOL "" FORCE)
    set(GGML_VULKAN_CHECK_RESULTS OFF CACHE BOOL "" FORCE)
    set(GGML_VULKAN_RUN_TESTS OFF CACHE BOOL "" FORCE)
endif()

# Llamatik 2.6.0 bundles its own libllama.so/libggml*.so. Building a second
# shared set under the same SONAMEs makes Android resolve the wrong ABI/API.
# Keep Nova's llama.cpp implementation inside libnova_llamacpp.so instead.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

if(ANDROID)
    # NDK не поставляет libomp — без этого кросс-сборка падает на этапе линковки.
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    # llamafile (tinyBLAS) не поддерживает Android — отключаем во время кросс-компиляции.
    set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        # Оптимизированные ядра Arm для Snapdragon/Exynos (i8mm, sve не форсируем —
        # базовый уровень инструкций определяет NDK, а не -march=armv8.7a).
        set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
    endif()
endif()

add_subdirectory(${NOVA_LLAMACPP_DIR} ${CMAKE_CURRENT_BINARY_DIR}/llama.cpp EXCLUDE_FROM_ALL)

target_compile_definitions(nova_llamacpp PRIVATE NOVA_WITH_LLAMACPP=1)
target_link_libraries(nova_llamacpp PRIVATE llama)

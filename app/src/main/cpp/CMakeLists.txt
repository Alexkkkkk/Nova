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

cmake_minimum_required(VERSION 3.22.1)

project(nova_llamacpp LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# llama.cpp подключается как сабмодуль и собирается в APK; если каталог отсутствует,
# сохраняется безопасный stub для диагностики.
set(NOVA_LLAMACPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp")

find_library(NOVA_LOG_LIBRARY log)

add_library(nova_llamacpp SHARED llamacpp_jni.cpp)

target_link_libraries(nova_llamacpp PRIVATE ${NOVA_LOG_LIBRARY})

if(EXISTS "${NOVA_LLAMACPP_DIR}/CMakeLists.txt")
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
else()
    message(WARNING
        "Nova: llama.cpp не найден в ${NOVA_LLAMACPP_DIR} — собираю stub-библиотеку. "
        "Добавьте сабмодуль, чтобы получить реальный инференс.")
endif()

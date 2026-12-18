# LlamaCppEngine: локальный инференс на устройстве

Документ описывает слой `LlamaCppEngine`, который заменяет `LocalAiEngine`
настоящей моделью GGUF через llama.cpp, оставаясь в рамках контракта `AiEngine`.

## 1. Что уже есть в ветке

| Файл | Роль |
| --- | --- |
| `app/src/main/java/com/nova/app/ai/LlamaCppEngine.kt` | реализация `AiEngine`, `external`-методы, handle как `Long`, безопасная загрузка `.so` |
| `app/src/main/java/com/nova/app/ai/LlamaPrompt.kt` | сборка промпта: ChatML / Llama 2 / plain, обрезка истории по бюджету символов |
| `app/src/main/cpp/llamacpp_jni.cpp` | JNI-мост: `nativeInit`, `nativeGenerate`, `nativeFree`, `nativeBuildInfoNative` |
| `app/src/main/cpp/CMakeLists.txt` | сборка llama.cpp из git submodule; иначе stub-библиотека |
| `app/src/test/java/com/nova/app/ai/LlamaPromptTest.kt` | JVM-тесты сборки промпта (без NDK) |

Сабмодуль `app/src/main/cpp/llama.cpp` закреплён на `b10354`
(`d2f83055d6e3`), где upstream исправил игнорирование CPU affinity mask на Android
(PR #26838). `taskset` остаётся запасным путём для старых или нестандартных прошивок.

## 2. Границы ответственности

`ChatViewModel` зависит от интерфейса, а не от реализации:

```kotlin
private val localEngine: AiEngine = LocalAiEngine()
```

Подмена — одна строка:

```kotlin
private val localEngine: AiEngine = LlamaCppEngine(
    modelPath = settings.localModelPath,          // путь к .gguf на устройстве
    systemPrompt = settings.systemPrompt,         // пока нет — передайте null
    template = ChatTemplate.CHATML,               // зависит от модели
    threads = 4,
    contextTokens = 2048,
    maxTokens = 256
)
```

Ни UI, ни сеть, ни Room менять не нужно.

## 3. Правила деградации

Движок **никогда не бросает исключение наружу** из `generate()`. Четыре ситуации
приводят к откату на `LocalAiEngine`:

| Ситуация | Причина в `lastFallbackReason` |
| --- | --- |
| `.so` не загрузилась | `нативная библиотека недоступна: …` |
| файла модели нет | `файл модели не найден: …` |
| `nativeInit` вернул 0 | `nativeInit вернул 0` |
| ошибка в native | текст `IllegalStateException` из C++ |

Состояние для диагностики: `describe()` и `nativeAvailable`. В stub-сборке
`nativeAvailable == false`, а `generate()` работает как обычный `LocalAiEngine` —
поэтому ветку можно мержить и собирать без NDK.

## 4. Сборка

Нативный слой включён по умолчанию:

```bash
# 1. llama.cpp как сабмодуль (НЕ вендорится в репозиторий)
git submodule add https://github.com/ggml-org/llama.cpp app/src/main/cpp/llama.cpp

# 2. сборка с NDK
./gradlew assembleDebug
```

Без сабмодуля CMake соберёт **stub**: все четыре JNI-символа экспортируются,
`nativeInit` бросает `IllegalStateException`, Kotlin откатывается на локальный слой.
Это позволяет проверять JNI-линковку до подключения реальной модели.

`abiFilters`: `arm64-v8a`, `armeabi-v7a`, `x86_64`.

## 5. Совместимость с llama.cpp

Код написан под актуальный C API и намеренно сконцентрирован в одном файле.
Если ваша ревизия llama.cpp отличается, править нужно только эти места:

| Вызов | Примечание |
| --- | --- |
| `#include "llama.h"` | единственный заголовок |
| `llama_model_load_from_file` | в старых ревизиях — `llama_load_model_from_file` |
| `llama_model_get_vocab` | в старых ревизиях vocab брался из модели напрямую |
| `llama_init_from_model` | ранее — `llama_new_context_with_model` |
| `llama_model_free` | ранее — `llama_free_model` |
| `llama_batch_get_one` | принимает указатель на токены |
| `llama_sampler_*` | цепочка сэмплеров: top-k, top-p, temp, dist |
| `llama_print_system_info` | **единственный** риск в `nativeBuildInfoNative`; при переименовании замените строку |
| `llama_kv_self_clear` | TODO: очистка KV-cache между диалогами |

## 6. Что осталось сделать (честный статус)

- [x] Контракт `AiEngine` реализован, подмена одной строкой.
- [x] Безопасная загрузка библиотеки, handle как `Long`, освобождение в `close()`.
- [x] Сборка промпта + JVM-тесты.
- [x] CMake + Gradle-флаг, stub-режим без NDK.
- [x] CI собирает native llama.cpp и проверяет Android unit tests/lint.
- [x] Встроенная Qwen2.5-1.5B Q4_K_M GGUF-модель (~1 ГБ) копируется из APK во внутреннее хранилище.
- [x] Выбор файла модели через SAF и сохранение пути в `SettingsRepository`.
- [x] KV-cache очищается перед каждым новым сообщением.
- [ ] Потоковая выдача токенов: сейчас `generate()` возвращает строку целиком,
      потому что таков контракт `AiEngine`. Для стриминга понадобится
      `AiEngine.stream(messages, onDelta)` и правка `ChatViewModel`.
- [ ] `NewStringUTF` и эмодзи: для 4-байтовых символов надёжнее возвращать
      `jbyteArray` и декодировать в Kotlin через `String(bytes, UTF_8)`.
- [ ] Бюджет памяти: `n_ctx` 2048 на 8 ГБ устройства; проверять через
      `python -m training.mobile_profile`.

## 7. MNN-AECS и альтернативные backend’ы

MNN-AECS не является drop-in заменой для текущего JNI-движка: исследование описывает
модифицированные thread/memory pools MNN, отдельный интерфейс переключения ядер и
внешний этап профилирования. Поэтому его нельзя включить заменой одной зависимости
без отдельного MNN backend, конвертации моделей и device benchmark. Текущий P0
закрыт обновлением llama.cpp и thermal/memory планированием; MNN-AECS оставлен как
отдельный P1-прототип.

## 8. Проверка бюджета памяти перед запуском

```bash
python -m training.mobile_profile \
  --params 1500000000 --ram 6 --quant int4 --ctx 2048 \
  --layers 28 --kv-heads 8 --head-dim 128
```

Если оценка не оставляет запаса под Android, уменьшайте `--ctx` до 1024 и
сокращайте `maxTokens`, а не количество слоёв.

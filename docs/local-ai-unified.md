# Локальный AI-слой: Llamatik + LiteRT-LM

Документ фиксирует, что в присланном наборе модулей подтвердилось, что было
ошибочно и что исправлено в `ai-local/`.

## 1. Зависимости

| Координата | Статус | Факт |
| --- | --- | --- |
| `com.llamatik:core:2.0.0` | существует | latest — `2.6.0`; в коде закреплён `2.6.0` |
| `com.google.ai.edge.litertlm:litertlm-android:0.21.0` | закреплено в Gradle | upstream LiteRT-LM v0.21.0 опубликован 17 Dec 2026; артефакт из Google Maven |
| `com.squareup.okhttp3:okhttp:5.5.1` | существует | latest — `5.5.1` |
| `com.llamatik:library` | устарело | в 2.0 переименовано в `com.llamatik:core` |

## 2. LlamaBridge

Подтверждено по README Llamatik: `initGenerateModel`, `generateStream`,
`generateStreamWithContext`, `generateWithContextStream`, `initMtp`,
`shutdownMtp`, `sessionReset/Save/Load`, `embed`, `updateGenerateParams`,
`nativeCancelGenerate`, `createSession`.

Правки в реализации:

* стриминг собран на лямбда-перегрузке `generateWithContextStream(onDelta, onDone, onError)`
  — не зависит от точных имён методов интерфейса `GenStream`;
* `updateGenerateParams(...)` вызывается **до** `initGenerateModel`, потому что
  `contextLength`, `numThreads`, `useMmap`, `flashAttention`, `batchSize`
  применяются только при загрузке модели;
* `initMtp(...)` вызывается **после** `initGenerateModel` (нужен trunk-контекст);
* добавлена отмена: `nativeCancelGenerate()` в `awaitClose`;
* `callbackFlow` вместо `flow` с пустым `onDelta` — иначе поток не эмитит токены.

## 3. LiteRT-LM

Для LiteRT-LM 0.21.0 используется callback API `Conversation.sendMessageStream`; старый `sendMessageAsync` в upstream помечен deprecated. Пример и сигнатуры следует сверять с [официальной Kotlin API документацией](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.21.0/docs/api/kotlin/getting_started.md).

```kotlin
EngineConfig(modelPath = path, backend = Backend.CPU())
Engine(config).use { it.initialize(); it.createConversation(ConversationConfig(systemInstruction = Contents.of(...))) }
conversation.sendMessageStream(prompt).collect { ... }
```

Правки в реализации:

* `sendMessageAsync` заменён на `sendMessageStream` (актуальный потоковый API);
* убран несуществующий параметр `cacheDir` из `EngineConfig`;
* `engine.initialize()` вызывается явно — конструктор сам модель не грузит;
* добавлено закрытие `Conversation` и `Engine` (нативные аллокации).

## 4. Размеры моделей (главная практическая ошибка)

`ModelManager.isDownloaded()` сравнивает длину файла с `sizeBytes` строго,
а `download()` удаляет файл при расхождении. Значит «примерный» размер =
вечная перекачка и «Неверный размер».

| Файл | В присланном коде | Реальный `Content-Length` |
| --- | --- | --- |
| `qwen2.5-0.5b-instruct-q4_k_m.gguf` | 397 807 424 | **491 400 032** |
| `gemma-4-E2B-it.litertlm` | 2 580 000 000 | **2 481 831 936** |

## 5. Термальный планировщик

`PowerManager.getThermalHeadroom()` возвращает коэффициент **0..1**
(1.0 — порог троттлинга). Порогов `>12 / >7 / >4` не существует; в `DeviceGuard.kt`
использована шкала 0..1 плюс `currentThermalStatus`.

## 6. Что осталось (P1)

* MNN-AECS, Adaptive Guard, mzCache — без проверенных публичных источников в
  этом репозитории не включались.
* Замена `LocalModelRuntime` на `UnifiedEngine` — после проверки на устройстве.

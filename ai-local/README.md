# :ai-local — локальный AI-слой Nova (Llamatik + LiteRT-LM)

Модуль намеренно **не подключён** к `settings.gradle.kts`: `:app` продолжает
собираться на текущем `LlamaCppEngine` + JNI, пока новый стек не проверен на
живом устройстве.

Подключение (когда будете готовы проверить на телефоне):

```kotlin
// settings.gradle.kts
include(":app")
include(":ai-local")
```

и в `app/build.gradle.kts`:

```kotlin
dependencies {
    implementation(project(":ai-local"))
}
```

## Состав

| Файл | Назначение |
| --- | --- |
| `ModelSpec.kt` | `EngineType`, каталог моделей, расчёт KV-кэша |
| `ModelManager.kt` | загрузка с докачкой по Range, проверка размера и места |
| `LlamatikEngine.kt` | llama.cpp через `LlamaBridge`: streaming, MTP, KV-сессии |
| `LiteRtEngine.kt` | LiteRT-LM: `Engine` / `Conversation` / GPU-NPU бэкенд |
| `UnifiedEngine.kt` | фасад: ровно один активный рантайм |
| `DeviceGuard.kt` | `MemoryGuard` (repack) + `ThermalScheduler` (троттлинг) |

## Проверено перед коммитом

* `com.llamatik:core` — существует, latest `2.6.0` (Maven Central).
* `com.google.ai.edge.litertlm:litertlm-android` — существует, latest `0.20.1`
  (Google Maven; в Maven Central артефакта нет — нужен репозиторий `google()`).
* `com.squareup.okhttp3:okhttp:5.5.1` — существует (Maven Central).
* Размеры файлов моделей взяты из реального `Content-Length`, а не из описаний.
* Имена методов `LlamaBridge` сверены с README проекта Llamatik.
* Метод стриминга LiteRT сверен с официальным сэмплом `Main.kt`.

## Не проверено

Компиляция и запуск на устройстве: в окружении сборки нет Android SDK/NDK.
Первый прогон `./gradlew :ai-local:assembleDebug` на машине с SDK — обязателен.

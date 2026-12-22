# :ai-local — локальный AI-слой Nova (Llamatik + LiteRT-LM)

Модуль включён в рабочую сборку Nova: `settings.gradle.kts` подключает
`:ai-local`, а `app/build.gradle.kts` использует его через
`implementation(project(":ai-local"))`. Runtime направляет GGUF в
Llamatik с JNI fallback и LiteRT-модели в LiteRT-LM. Фактический маршрут
описан в [docs/llamacpp-engine.md](../docs/llamacpp-engine.md).

## Состав

| Файл | Назначение |
| --- | --- |
| `ModelSpec.kt` | `EngineType`, каталог моделей, расчёт KV-кэша |
| `ModelManager.kt` | загрузка с докачкой по Range, проверка размера и места |
| `LlamatikEngine.kt` | llama.cpp через Llamatik: streaming, MTP, KV-сессии |
| `LiteRtEngine.kt` | LiteRT-LM: `Engine` / `Conversation` / GPU-NPU backend |
| `UnifiedEngine.kt` | фасад локальных backend |
| `DeviceGuard.kt` | `MemoryGuard` и `ThermalScheduler` |

## Зафиксированные зависимости

* `com.llamatik:core:2.6.0` — версия закреплена в Gradle.
* `com.google.ai.edge.litertlm:litertlm-android:0.21.0` — версия закреплена
  в Gradle; upstream выпустил LiteRT-LM v0.21.0 17 декабря 2026 года.
* `com.squareup.okhttp3:okhttp:5.5.1` — версия закреплена в Gradle.
* Репозитории Google Maven и Maven Central объявлены централизованно в
  `settings.gradle.kts`.

CI проверяет компиляцию и собирает provenance-артефакт с SHA-256 фактически
разрешённого Llamatik AAR. Этот checksum подтверждает идентичность загруженного
AAR, но не доказывает его соответствие конкретной upstream-сборке.

## LiteRT-LM API

`LiteRtEngine` использует callback API `Conversation.sendMessageStream`,
доступный в LiteRT-LM 0.21.0. Старый `sendMessageAsync` в upstream
0.21.0 deprecated; новые изменения следует делать на `sendMessageStream`.
Реальное выполнение и GPU/CPU fallback необходимо проверять на физических
устройствах; успешная компиляция не подтверждает аппаратное ускорение.

## Проверки

```bash
./gradlew --no-daemon :ai-local:compileDebugKotlin
./gradlew --no-daemon :app:testDebugUnitTest lint :app:assembleDebug
```

Полный список device checks — в [docs/device-testing.md](../docs/device-testing.md).

# Nova

**Нативное Android-приложение для локального AI-чата.** Модели запускаются на устройстве; для обычного inference не нужны облачный AI-провайдер, API-ключ или подключение к интернету.

**A native Android app for on-device AI chat.** Models run locally; normal inference requires no cloud AI provider, API key, or internet connection.

[![CI](https://github.com/Alexkkkkk/Nova/actions/workflows/ci.yml/badge.svg)](https://github.com/Alexkkkkk/Nova/actions/workflows/ci.yml)
[![Release](https://github.com/Alexkkkkk/Nova/actions/workflows/release.yml/badge.svg)](https://github.com/Alexkkkkk/Nova/actions/workflows/release.yml)
[![Latest release](https://img.shields.io/github/v/release/Alexkkkkk/Nova?display_name=tag)](https://github.com/Alexkkkkk/Nova/releases)
[![Version](https://img.shields.io/badge/version-v0.8.29-blue)](https://github.com/Alexkkkkk/Nova/releases/tag/v0.8.29)
[![Android](https://img.shields.io/badge/Android-API%2026%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

**Навигация:** [Русский](#русский) · [English](#english) · [Сборка](#сборка) · [Документация](#документация)

---

## Русский

### Что такое Nova

Nova — Android-приложение на Kotlin и Jetpack Compose для локального чата с языковыми моделями. История хранится на устройстве. Сетевые функции — GitHub-интеграция, проверка обновлений и получение моделей — используются только по соответствующим действиям пользователя; они не являются облачным AI-инференсом.

Если ни одна языковая модель не запустилась, приложение может показать ответ `LocalAiEngine`. Это детерминированный rule-based fallback, а не языковая модель.

### Возможности

- Потоковая генерация и история диалогов на устройстве.
- Локальный inference для поддерживаемых GGUF- и LiteRT-LM-моделей.
- Встроенная Qwen2.5-1.5B-Instruct Q4_K_M в релизном APK; на первом запуске файл копируется во внутреннее хранилище и проверяется.
- Импорт пользовательского GGUF во внутреннее хранилище приложения.
- Светлая, тёмная и системная темы; голосовой ввод и озвучивание ответов поддерживаются функциями приложения/Android.
- Необязательная интеграция с GitHub для проверки токена и отправки выбранного файла отдельным commit; перед отправкой приложение запрашивает подтверждение.
- Проверка обновлений из GitHub Releases с проверкой SHA-256, версии и подписи APK.

### Как работает локальный inference

| Формат / путь | Поведение |
| --- | --- |
| GGUF | Nova сначала использует Llamatik; при неудаче пробует собственный JNI-адаптер llama.cpp. |
| LiteRT-LM | Для совместимой модели используется backend LiteRT-LM. |
| Нативные backend не запустились | Доступен `LocalAiEngine` — фиксированные правила и шаблоны, не полноценная языковая модель. |

Сабмодуль JNI зафиксирован на upstream llama.cpp `b12604`, commit [`46eb1742db6d2caec1bfa848c5702b1bdcc815e5`](https://github.com/ggml-org/llama.cpp/commit/46eb1742db6d2caec1bfa848c5702b1bdcc815e5). Это pin только для JNI fallback Nova. Отдельная Maven-зависимость `com.llamatik:core:2.6.0` использует в upstream-теге Llamatik [`v2.6.0`](https://github.com/ferranpons/llamatik/tree/v2.6.0) `llama.cpp v1.1.0`, зафиксированный там commit [`171527522610996f5f0acf12334e185156ca8f44`](https://github.com/ggml-org/llama.cpp/commit/171527522610996f5f0acf12334e185156ca8f44). Это подтверждает версию исходников Llamatik, но само по себе не является побайтной аттестацией опубликованного Maven AAR. Не следует подменять этот pin номером `b9574`: он не подтверждён для используемого Nova артефакта. Подробности о backend, pin и проверенных advisories — в [docs/llamacpp-engine.md](docs/llamacpp-engine.md).

### Модели и безопасность файлов

Релизный APK включает Qwen2.5-1.5B Q4_K_M (986,048,768 байт). При подготовке проверяются точный размер и SHA-256:

```text
1adf0b11065d8ad2e8123ea110d1ec956dab4ab038eab665614adba04b6c3370
```

Пользовательские GGUF копируются отдельно от встроенной модели, с потоковым лимитом 4 GiB и базовой проверкой сигнатуры формата. Это не полная структурная проверка и не подтверждение происхождения файла: импортируйте модели только из доверенных источников. Дополнительные сведения — в [SECURITY.md](SECURITY.md).

На Snapdragon 680 компактная Qwen2.5-0.5B Q4_K_M из каталога предпочтительнее встроенной 1.5B-модели. Nova не скачивает её автоматически; пользователь выбирает и загружает её явно. Рекомендации и ограничения производительности описаны в [docs/llamacpp-engine.md](docs/llamacpp-engine.md) и [docs/device-testing.md](docs/device-testing.md).

### Быстрый старт

**Установить:** скачайте APK со страницы [Releases](https://github.com/Alexkkkkk/Nova/releases) и установите его на Android 8.0 (API 26) или новее. Обычный inference работает офлайн после установки.

**Собрать из исходников:** нужны JDK 17, Android SDK Platform 37, Android NDK и CMake 3.22.1. Gradle/Android Gradle Plugin могут установить требуемые компоненты SDK при наличии подходящей конфигурации.

```bash
git clone https://github.com/Alexkkkkk/Nova.git
cd Nova
git submodule update --init --recursive

# Необязательно для debug-сборки; требуется для APK с той же встроенной моделью,
# что и у релиза. Скачивает около 1 ГБ и проверяет файл по размеру и SHA-256.
./scripts/prepare_local_model.sh

./gradlew --no-daemon :app:assembleDebug
```

APK debug появится в `app/build/outputs/apk/debug/`. `local.properties` с путём к Android SDK создаётся локально и не коммитится. Если модель не подготовлена, встроенного GGUF в локальной сборке не будет.

**Собрать диагностическую stub-версию без JNI:**

```bash
./gradlew --no-daemon :app:assembleDebug -Pnova.enableNative=false
```

Эта опция отключает Nova JNI-сборку и не превращает rule-based `LocalAiEngine` в языковую модель.

### Проверки и CI

Локальные проверки:

```bash
./gradlew --no-daemon :app:testDebugUnitTest lint :app:assembleDebug
python -m pytest -q
```

CI выполняет Python-тесты и проверки синтаксиса, Android unit tests, lint и сборку debug APK; также проверяет, что JNI-библиотека Nova не зависит от конфликтующих `libllama.so`/`libggml*.so` Llamatik. После сборки CI сохраняет отчёт provenance: SHA-256 фактически разрешённого Llamatik AAR, граф зависимостей, git revision, JNI pin и хэши APK/native `.so`. Этот отчёт подтверждает идентичность артефактов в конкретном запуске, но не заменяет upstream-подписанную аттестацию или воспроизводимую сборку AAR. Реальная скорость, расход RAM и совместимость моделей требуют проверки на целевых устройствах.

### Структура репозитория

```text
app/                    Android-приложение, Compose UI, runtime и JNI-адаптер
ai-local/               Оркестрация локальных AI backend
training/               Экспериментальный локальный учебный Transformer
scripts/                Подготовка модели, GGUF и проверки релиза
docs/                   Документация, тестирование и исследования
.github/workflows/      CI и сборка релизов
```

### Документация

- [Автономное саморазвитие: политика, фоновый цикл и ограничения](docs/self-development.md)
- [Облачные AI-учителя: подключение и границы приватности](docs/cloud-teachers.md)
- [Локальные backend, llama.cpp pin, model integrity и ограничения](docs/llamacpp-engine.md)
- [Чек-лист тестирования на устройствах](docs/device-testing.md)
- [Политика безопасности](SECURITY.md)
- [GitHub-интеграция в приложении](docs/github-integration.md)
- [Мобильный inference: практические варианты и ограничения](docs/mobile-inference.md)
- [Исследование памяти Qwen2.5-1.5B](docs/memory-research-qwen15b-1.5gb.md)
- [Эксперимент PROTEUS](docs/proteus.md)
- [Учебная модель и обучение](training/README.md)
- [Как внести изменения](CONTRIBUTING.md)

### Релизы и участие

CI запускается на push и pull request в `main`. Релизный workflow запускается тегом `v*`, проверяет, что версия совпадает с настройками приложения и commit входит в `main`, прогоняет тесты и lint, затем собирает подписанный APK и публикует SHA-256 рядом с ним. Публикация релиза требует настроенных GitHub Actions secrets для release-подписи.

Для сообщения об уязвимости следуйте [SECURITY.md](SECURITY.md); предложения по коду — через issue или pull request согласно [CONTRIBUTING.md](CONTRIBUTING.md).

### Лицензия

Nova распространяется по лицензии [MIT](LICENSE).

---

## English

Nova is a native Android app for on-device AI chat, built with Kotlin and Jetpack Compose. Conversation history is stored locally. GitHub integration, update checks and model downloads are optional network features; they are not cloud AI inference.

### Highlights

- Streaming chat and on-device conversation history.
- Local inference for supported GGUF and LiteRT-LM models.
- Release APK bundles Qwen2.5-1.5B-Instruct Q4_K_M; the model is copied to private app storage and checked before use.
- User-imported GGUF files are stored separately, capped at 4 GiB during streaming copy and checked for GGUF magic. This is not full structural validation or provenance verification; import files only from trusted sources.
- Optional GitHub file publishing requires an in-app confirmation. APK updates are checked for SHA-256, version and signer.
- If native inference is unavailable, `LocalAiEngine` can provide a deterministic rule-based fallback. It is not a language model.

GGUF inference tries Llamatik first and then Nova's JNI adapter. Nova's JNI submodule is pinned to upstream llama.cpp `b12604` (`46eb1742db6d2caec1bfa848c5702b1bdcc815e5`). The separate Maven dependency `com.llamatik:core:2.6.0` points, in upstream Llamatik tag [`v2.6.0`](https://github.com/ferranpons/llamatik/tree/v2.6.0), to llama.cpp `v1.1.0` at commit [`171527522610996f5f0acf12334e185156ca8f44`](https://github.com/ggml-org/llama.cpp/commit/171527522610996f5f0acf12334e185156ca8f44). This documents upstream source provenance, not a byte-for-byte attestation of the published Maven AAR; do not report `b9574` as the version of Nova's resolved artifact. See [docs/llamacpp-engine.md](docs/llamacpp-engine.md) for backend and security details.

### Build

Requirements: JDK 17, Android SDK Platform 37, Android NDK and CMake 3.22.1. Android 8.0 (API 26) or later is supported.

```bash
git clone https://github.com/Alexkkkkk/Nova.git
cd Nova
git submodule update --init --recursive

# Optional for debug builds; required to bundle the release model (~1 GB).
./scripts/prepare_local_model.sh

./gradlew --no-daemon :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/`. To build the diagnostic stub without Nova's JNI backend, add `-Pnova.enableNative=false`. If the model preparation script is skipped, the local APK will not contain the bundled GGUF.

### Test and learn more

```bash
./gradlew --no-daemon :app:testDebugUnitTest lint :app:assembleDebug
python -m pytest -q
```

CI runs the Python and Android checks, lint and debug build. For real-device RAM and performance checks, use [docs/device-testing.md](docs/device-testing.md).

- [Local inference and llama.cpp provenance](docs/llamacpp-engine.md)
- [Security policy](SECURITY.md)
- [Device testing](docs/device-testing.md)
- [Training README](training/README.md)
- [Contributing](CONTRIBUTING.md)
- [MIT License](LICENSE)

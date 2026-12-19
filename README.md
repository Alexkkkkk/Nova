# Nova

Лёгкое автономное Android-приложение Nova с собственным локальным AI-слоем.
Nova is a local-only Android application with its own on-device AI layer.

[![CI](https://github.com/Alexkkkkk/Nova/actions/workflows/ci.yml/badge.svg)](https://github.com/Alexkkkkk/Nova/actions/workflows/ci.yml)
[![Release](https://github.com/Alexkkkkk/Nova/actions/workflows/release.yml/badge.svg)](https://github.com/Alexkkkkk/Nova/actions/workflows/release.yml)
[![Latest release](https://img.shields.io/github/v/release/Alexkkkkk/Nova?display_name=tag)](https://github.com/Alexkkkkk/Nova/releases)
[![Release date](https://img.shields.io/github/release-date/Alexkkkkk/Nova)](https://github.com/Alexkkkkk/Nova/releases)
[![Version](https://img.shields.io/badge/version-v0.8.6-blue)](https://github.com/Alexkkkkk/Nova/releases/tag/v0.8.6)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF.svg?logo=kotlin)](https://kotlinlang.org)
[![Platform](https://img.shields.io/badge/Android-minSdk%2026%20·%20targetSdk%2035-3DDC84.svg?logo=android)](https://developer.android.com)
[![Bundled model](https://img.shields.io/badge/model-Qwen2.5--1.5B%20Q4__K__M-ff6f00)](https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

---

## 🇷🇺 Русский

**Nova** — нативное Android-приложение (Kotlin + Jetpack Compose) для переписки с языковыми моделями.
Работает только на устройстве: сообщения не отправляются сторонним AI-провайдерам,
внешние AI-ключи и OpenAI-совместимые серверы отключены.

### Возможности

- 💬 **Стриминговый чат**: ответ печатается по мере генерации (локальный поток токенов, без сети)
- 🧠 **Собственный AI-слой**: локальные ответы без сети, регистрации и API-ключа
- 🧪 **PROTEUS (эксперимент)**: PyTorch-модуль маршрутизации и динамических LoRA-патчей; пока не подключён к Android-инференсу
- 🗂 **История диалогов** в Room: список чатов, переключение, удаление
- 🎨 **Тёмная / светлая / системная тема** (DataStore)
- 🎤 **Голосовой ввод** через `RecognizerIntent` (ru-RU)
- 📝 **Markdown** в ответах модели (Markwon)
- 📦 **Локальные модели**: импорт GGUF во внутреннее хранилище приложения
- 🐙 **GitHub**: подключение fine-grained token и создание/обновление файла отдельным commit через GitHub API
- 🧰 **Действия над сообщением** (долгое нажатие): копировать, выбрать текст, повторить, нравится / не нравится, читать вслух (TTS), поделиться, «расход за этот раунд» (оценка токенов и время ответа)
- 🔌 **Панель Connectors**: «Add connectors» / «Manage connectors» и список коннекторов; реально подключены GitHub и Google Colab (внешняя ссылка), остальные помечены как недоступные в офлайн-сборке
- 🔄 **Автообновление** из GitHub Releases (проверка при запуске, скачивание APK, установка)
- 🤖 **CI/CD**: сборка debug-APK на каждый push/PR, подписанный релиз по тегу `v*`

### Стек

| Слой | Технологии |
| --- | --- |
| Язык / UI | Kotlin 2.5.0 (встроенный Kotlin в AGP), Jetpack Compose, Material 3 |
| Сборка | Gradle wrapper 9.9.4, AGP 9.5.3, JDK 17, `compileSdk 37`, `minSdk 26`, `targetSdk 35` |
| Сеть | Не используется для AI-инференса; интернет нужен только для необязательных GitHub-функций |
| GitHub | GitHub REST API, fine-grained token в EncryptedSharedPreferences |
| Хранение | Room 2.8.5 (KSP), DataStore Preferences, EncryptedSharedPreferences |
| Разметка | Markwon 4.6 |

### Структура

```
Nova/
├── app/src/main/java/com/nova/app/
│   ├── MainActivity.kt            # точка входа, проверка обновлений
│   ├── data/                      # SettingsRepository, ThemeRepository, Room (db/)
│   ├── ai/LocalAiEngine.kt         # встроенный автономный fallback
│   ├── ai/LlamaCppEngine.kt        # локальный GGUF-инференс через llama.cpp
│   ├── network/GitHubClient.kt    # проверка токена и коммит файла через GitHub REST API
│   ├── ui/                        # NovaApp.kt (Compose), theme/Theme.kt
│   ├── update/AutoUpdater.kt      # автообновление через GitHub Releases
│   └── viewmodel/ChatViewModel.kt # состояние чата, работа с БД
├── training/                      # учебная собственная модель 10–50M параметров
│   ├── proteus/                    # эксперимент: router, hypernetwork, profile и distillation
│   ├── nova_lm.py                 # Transformer: RoPE, RMSNorm, SwiGLU, KV-cache
│   ├── train.py                   # локальное обучение и checkpointing
│   ├── generate.py                # локальный инференс
│   └── README.md                  # инструкции без API и интернета
├── .github/workflows/             # ci.yml (сборка APK), release.yml (релиз по тегу)
│   ├── ISSUE_TEMPLATE/            # шаблоны баг-репорта и идеи
│   └── dependabot.yml             # автообновление зависимостей
├── CONTRIBUTING.md                # как собирать и присылать изменения
├── SECURITY.md                    # политика безопасности
└── docs/roadmap.md                # план развития
```

### Сборка

```bash
git clone https://github.com/Alexkkkkk/Nova.git
cd Nova
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
```

Требуется JDK 17 и Android SDK Platform 37. Файл `local.properties` с путём к SDK создаётся локально и не коммитится.

### Настройка и первый запуск

1. Установите APK (из [Releases](https://github.com/Alexkkkkk/Nova/releases) или собранный локально).
2. Без настроек приложение сразу работает в автономном режиме на устройстве.
3. Для более сильного локального inference откройте **Настройки → Собственный AI-слой → Импортировать GGUF-модель**.
4. Напишите сообщение. Nova использует только локальную GGUF-модель или встроенный `LocalAiEngine`.

> ⚠️ Внешние AI-провайдеры удалены из приложения. AI-инференс выполняется только локально.

`LocalAiEngine` — встроенная rule-based fallback-заглушка (фиксированные шаблоны и regex), а не
языковая AI-модель. Она гарантирует технический ответ даже без загруженной модели или при ошибке
нативного inference. Для настоящего локального AI inference в приложении можно открыть
**Настройки → Собственный AI-слой → Импортировать GGUF-модель**. В релизный APK встраивается
Qwen2.5-1.5B Q4_K_M GGUF (~1 ГБ, файл `nova-model.gguf`), которая автоматически копируется во
внутреннее хранилище при первом сообщении. Nova использует `LlamaCppEngine` без сети. Если
модель не загрузилась, причина показывается в интерфейсе, а движок безопасно возвращается к
`LocalAiEngine`. Для устройств с менее чем 4 ГБ RAM в каталоге осталась компактная
Qwen2.5-0.5B Q2_K.

Для реальной генерации llama.cpp подключён как сабмодуль (`.gitmodules`) и собирается вместе с приложением:

```bash
git submodule update --init   # однократно, подтягивает llama.cpp
./gradlew assembleDebug       # нативный llama.cpp собирается по умолчанию
```

Нативный llama.cpp включён в обычную сборку APK (`nova.enableNative` по умолчанию `true`).
Stub-режим можно включить только явно через `-Pnova.enableNative=false` для служебной диагностики.

### Проверка на устройствах

Чек-лист приёмки на реальных устройствах (RAM-бюджеты, fallback-поведение,
шаблон баг-репорта) — [docs/device-testing.md](docs/device-testing.md).
CI собирает APK и прогоняет JVM/pytest-тесты, но ручную проверку на
конкретном устройстве он не заменяет.

### Исследования

- [Снижение потребления Qwen2.5-1.5B до ≤ 1,5 ГБ ОЗУ](docs/memory-research-qwen15b-1.5gb.md) —
  открытая исследовательская задача: квантование весов и KV-кэша,
  per-tensor allocation (Pollard), критерии успеха и альтернативный план
  (SmolLM2-360M / LFM2-350M) для устройств с 1,5 ГБ RAM.

Первый подтверждённый device benchmark: Xiaomi 2201117TG, Android 13/API 33,
Qwen2.5-1.5B Q4_K_M через `llama.cpp (JNI)`, `native=true`, 2163 MB доступно,
1544 MB оценка MemoryGuard и 1688133 kB process PSS. Модель запускается стабильно,
но строгая цель ≤ 1,5 ГБ PSS этим измерением ещё не подтверждена.

### Запуск и устранение неполадок

| Сценарий | Решение |
| --- | --- |
| Нормальная сборка | `git submodule update --init` → `./gradlew assembleDebug` (нативный llama.cpp собирается по умолчанию) |
| Сборка не удалась, нужен рабочий чат | Установите релизный APK из [Releases](https://github.com/Alexkkkkk/Nova/releases): встроенная Qwen2.5-1.5B Q4_K_M (~1 ГБ; нужно 2–3 ГБ свободного места), копируется и запускается без интернета |
| Устройство с < 4 ГБ RAM | В **Настройки → Собственный AI-слой** выберите компактную Qwen2.5-0.5B Q2_K из каталога моделей |
| Подозрение на сбой нативного слоя | Соберите с `-Pnova.enableNative=false`: если в stub-сборке проблема исчезла — дело в нативной компиляции, а не в UI или хранилище |
| Вылеты, медленный первый запуск | Закройте фоновые приложения (для модели 1.5B желательно 6 ГБ+ RAM), используйте arm64-v8a устройство; причина последнего отката на шаблонный движок видна в UI и в `LlamaCppEngine.lastFallbackReason`, для логов — `adb logcat` (см. [docs/device-testing.md](docs/device-testing.md)) |
| Проблема воспроизводится | Проверьте открытые issues и создайте новый по шаблону из docs/device-testing.md |

### Отправка кода в GitHub

Откройте **Настройки (шестерёнка) → GitHub · подключить и отправить код** и добавьте fine-grained personal access token,
ограниченный нужным репозиторием и разрешением **Contents: Read and write** — write необходим,
потому что Nova сама создаёт коммиты с файлами; других разрешений токену не давайте.
Nova проверит токен,
сохранит его в шифрованных настройках Android и будет обращаться прямо к `api.github.com`.
Укажите `owner/repo`, ветку (необязательно), путь, сообщение коммита и содержимое файла. Перед
отправкой приложение покажет подтверждение; можно создать новый файл или обновить существующий.
Редактор можно заполнить последним ответом Nova (один fenced code block извлекается автоматически), затем проверить и при необходимости поправить код.
Лимит Nova — 1 MiB на файл за один commit. Токен можно отключить и удалить из хранилища приложения.
Подробности и ограничения — в [`docs/github-integration.md`](docs/github-integration.md).

### Учебная собственная модель

Для обучения модели с нуля используйте каталог [`training/`](training/). Это отдельный
полностью локальный учебный стек: byte-level токенизатор, decoder-only Transformer,
RoPE, RMSNorm, SwiGLU, обучение на собственном корпусе, checkpointing и генерация с KV-cache.
Он не скачивает готовые модели и не использует внешние API-ключи или AI-сервисы.

```bash
cd Nova
python -m venv .venv
. .venv/bin/activate
pip install -r training/requirements.txt
python -m training.train --data data.txt --steps 1000 --out checkpoints/nova.pt
python -m training.generate --checkpoint checkpoints/nova.pt --prompt "Nova, "
```

Подробности и ограничения учебной конфигурации — в [`training/README.md`](training/README.md).
Практические решения для запуска на телефоне — в [`docs/mobile-inference.md`](docs/mobile-inference.md):
MNN/llama.cpp, INT4/INT8, mmap, ограничение контекста, KV-cache и chunked loading.
Экспериментальная идея генеративных весов SeedLM описана в [`docs/seedlm.md`](docs/seedlm.md);
её бюджет можно оценить командой `python -m training.seedlm_profile`. Это исследовательская
гипотеза, а не готовая замена llama.cpp/MNN.
Эксперимент PROTEUS и его ограничения описаны в [`docs/proteus.md`](docs/proteus.md) и [`training/proteus/README.md`](training/proteus/README.md).

### CI и релизы

- **CI** (`.github/workflows/ci.yml`) — Python `pytest` (включая PROTEUS и обучение), Android `testDebugUnitTest`, блокирующий lint и `assembleDebug`; APK и lint-отчёт доступны как артефакты.
- **Auto-merge** (`.github/workflows/dependabot-automerge.yml`) — обычные не-draft PR из этой репозитории squash-сливаются только после успеха обоих CI job для того же commit; PR из форков остаются ручными.
- **Release** (`.github/workflows/release.yml`) — только по тегу `v*`: проверяет принадлежность коммита `main`, совпадение тега с `versionName` и рост `versionCode`, повторно запускает тесты и lint, собирает подписанный APK и SHA-256 и публикует GitHub Release.
- Обновление версии: установить `versionName` точно в формат `MAJOR.MINOR.PATCH` из тега и увеличить `versionCode` относительно всех предыдущих релизов; после merge в `main`:
  ```bash
  git tag vX.Y.Z && git push origin vX.Y.Z
  ```

Подписанный релиз требует repository secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
`KEY_PASSWORD`. Release- и debug-сборки подписываются разными ключами: release-ключ существует
только в CI Secrets, debug-сборки подписываются стандартным отладочным ключом Android
(`~/.android/debug.keystore`). Это изолирует release-подпись от компрометации debug-окружения;
обновление release-APK поверх старой версии ставится release-ключом.

### Участие

См. [CONTRIBUTING.md](CONTRIBUTING.md) — как собрать и прислать изменения, и [SECURITY.md](SECURITY.md) —
как сообщить об уязвимости и что делать с ключами.

---

## 🇬🇧 English

**Nova** is a native Android chat client (Kotlin + Jetpack Compose) for talking to language models.
It runs entirely on the device: messages are never sent to third-party AI providers, and external
AI keys and OpenAI-compatible servers are disabled.

### Features

- 💬 **Streaming chat**: replies appear as they are generated (local token streaming, no network)
- 🧠 **Own AI layer**: local answers with no network, sign-up or API key
- 🤖 **Bundled model**: Qwen2.5-1.5B Q4_K_M GGUF (~1 GB) runs on-device via llama.cpp
- 🧪 **PROTEUS (experiment)**: PyTorch routing module with dynamic LoRA patches; not yet wired into Android inference
- 🗂 **Conversation history** in Room: chat list, switching, deletion
- 🎨 **Dark / light / system theme** (DataStore)
- 🎤 **Voice input** via `RecognizerIntent` (ru-RU)
- 📝 **Markdown** in model replies (Markwon)
- 📦 **Local models**: import GGUF files into app-internal storage
- 🐙 **GitHub**: connect a fine-grained token and create/update a file as a single commit via the GitHub API
- 🧰 **Message actions** (long press): copy, select text, retry, like / dislike, read aloud (TTS), share, "cost per round" (token estimate and response time)
- 🔌 **Connectors panel**: "Add connectors" / "Manage connectors" and a connector list; GitHub and Google Colab (external link) are really connected, the rest are marked unavailable in the offline build
- 🔄 **Auto-update** from GitHub Releases (check on launch, APK download, install)
- 🤖 **CI/CD**: debug APK on every push/PR, signed release on `v*` tags

### Stack

| Layer | Technologies |
| --- | --- |
| Language / UI | Kotlin 2.5.0 (built-in Kotlin in AGP), Jetpack Compose, Material 3 |
| Build | Gradle wrapper 9.9.4, AGP 9.5.3, JDK 17, `compileSdk 37`, `minSdk 26`, `targetSdk 35` |
| Network | Not used for AI inference; internet is needed only for optional GitHub features |
| GitHub | GitHub REST API, fine-grained token in EncryptedSharedPreferences |
| Storage | Room 2.8.5 (KSP), DataStore Preferences, EncryptedSharedPreferences |
| Markup | Markwon 4.6 |

### Build

```bash
git clone https://github.com/Alexkkkkk/Nova.git
cd Nova
git submodule update --init   # one-time, pulls llama.cpp
./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
```

Requires JDK 17 and Android SDK Platform 37. `local.properties` with the SDK path is created
locally and not committed. Native llama.cpp is compiled by default (`nova.enableNative` defaults
to `true`); force the stub build only for diagnostics with `-Pnova.enableNative=false`.

### On-device testing

A manual acceptance checklist for real devices (RAM budgets, fallback behavior,
bug-report template) lives in [docs/device-testing.md](docs/device-testing.md).
CI builds the APK and runs the JVM/pytest suites, but it cannot replace a
hands-on check on the specific device you target.

### Research

- [Shrinking Qwen2.5-1.5B to fit ≤ 1.5 GB RAM](docs/memory-research-qwen15b-1.5gb.md) —
  an open research task: weight and KV-cache quantization, per-tensor
  allocation (Pollard), success criteria and a fallback plan
  (SmolLM2-360M / LFM2-350M) for 1.5 GB RAM devices.

### Troubleshooting

| Scenario | Solution |
| --- | --- |
| Normal build | `git submodule update --init` → `./gradlew assembleDebug` (native llama.cpp is compiled by default) |
| Build fails, need a working chat | Install the release APK from [Releases](https://github.com/Alexkkkkk/Nova/releases): bundled Qwen2.5-1.5B Q4_K_M (~1 GB; 2–3 GB free storage required), copied and started with no network |
| Device with < 4 GB RAM | In **Settings → Own AI layer**, pick the compact Qwen2.5-0.5B Q2_K from the model catalog |
| Suspected native-layer failure | Build with `-Pnova.enableNative=false`: if the problem disappears in the stub build, native compilation is the culprit, not the UI or storage |
| Crashes, slow first run | Close background apps (6 GB+ RAM recommended for the 1.5B model), use an arm64-v8a device; the last fallback reason is visible in the UI and in `LlamaCppEngine.lastFallbackReason`, for logs use `adb logcat` (see [docs/device-testing.md](docs/device-testing.md)) |
| Problem persists | Check open issues and file a new one using the template from docs/device-testing.md |

### Setup and first run

1. Install the APK (from [Releases](https://github.com/Alexkkkkk/Nova/releases) or a local build).
2. With no settings, the app works out of the box in on-device autonomous mode.
3. The release APK bundles a Qwen2.5-1.5B Q4_K_M GGUF model (~1 GB, `nova-model.gguf`). It is copied
   into internal storage on first use and runs through `LlamaCppEngine` with no network.
4. For a different local model, open **Settings → Own AI layer → Import GGUF model**.
5. If the model fails to load, the reason is shown in the UI and the engine safely falls back to the
   rule-based `LocalAiEngine` stub (fixed templates + regex), not a language model. For devices
   with less than 4 GB of RAM, a compact Qwen2.5-0.5B Q2_K remains available in the model catalog.

> ⚠️ External AI providers have been removed from the app. AI inference runs only locally.

### Pushing code to GitHub

Open **Settings (gear) → GitHub · connect and push code** and add a fine-grained personal access
token scoped to the target repository with the **Contents: Read and write** permission — write is
required because Nova creates file commits itself; grant no other permissions. Nova verifies the
token, stores it in Android encrypted preferences and talks directly to `api.github.com`. Specify
`owner/repo`, an optional branch, path, commit message and file contents; the app shows a
confirmation before pushing. You can create a new file or update an existing one. The editor can
be prefilled with Nova's latest reply (a single fenced code block is extracted automatically) for
review before publishing. Nova's limit is 1 MiB per file per commit. The token can be disconnected
and deleted from the app's storage. Details and limitations: [`docs/github-integration.md`](docs/github-integration.md).

### Training your own model

The [`training/`](training/) directory holds a fully local training stack: a byte-level tokenizer,
a decoder-only Transformer with RoPE, RMSNorm and SwiGLU, training on your own corpus,
checkpointing and KV-cache generation. It downloads no prebuilt models and uses no external API
keys or AI services.

```bash
python -m venv .venv
. .venv/bin/activate
pip install -r training/requirements.txt
python -m training.train --data data.txt --steps 1000 --out checkpoints/nova.pt
python -m training.generate --checkpoint checkpoints/nova.pt --prompt "Nova, "
```

Details: [`training/README.md`](training/README.md). Practical options for running on a phone —
MNN / llama.cpp, INT4 / INT8, mmap, context limits, KV-cache and chunked loading — are covered in
[`docs/mobile-inference.md`](docs/mobile-inference.md). The experimental SeedLM generative-weights
idea is described in [`docs/seedlm.md`](docs/seedlm.md) (a research hypothesis, not a ready
replacement for llama.cpp / MNN). The PROTEUS experiment and its limits are described in
[`docs/proteus.md`](docs/proteus.md) and [`training/proteus/README.md`](training/proteus/README.md).

### CI and releases

- **CI** (`.github/workflows/ci.yml`) — Python `pytest` (including PROTEUS and training), Android
  `testDebugUnitTest`, blocking lint and `assembleDebug`; the APK and lint report are uploaded as artifacts.
- **Auto-merge** (`.github/workflows/dependabot-automerge.yml`) — regular non-draft PRs from this
  repository are squash-merged only after both CI jobs pass for the same commit; fork PRs stay manual.
- **Release** (`.github/workflows/release.yml`) — `v*` tags only: verifies the commit belongs to
  `main`, the tag matches `versionName` and `versionCode` grows, re-runs tests and lint, builds a
  signed APK plus SHA-256 and publishes a GitHub Release.
- Version bump: set `versionName` exactly to the `MAJOR.MINOR.PATCH` format of the tag and increase
  `versionCode` above all previous releases; after merging to `main`:
  ```bash
  git tag vX.Y.Z && git push origin vX.Y.Z
  ```

The signed release requires repository secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
`KEY_PASSWORD`. Release and debug builds are signed with different keys: the release key exists only
in CI secrets, while debug builds use the standard Android debug keystore (`~/.android/debug.keystore`).
This isolates release signing from debug-environment compromise; a release APK update over an older
version is signed with the release key.

### Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for how to build and submit changes, and
[SECURITY.md](SECURITY.md) for how to report a vulnerability and handle keys.

---

## Лицензия / License

Проект распространяется по лицензии MIT — см. [LICENSE](LICENSE).
Released under the MIT License — see [LICENSE](LICENSE).

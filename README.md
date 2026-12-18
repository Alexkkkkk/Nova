# Nova

Лёгкое автономное Android-приложение Nova с собственным локальным AI-слоем.
Nova is a local-only Android application with its own on-device AI layer.

[![CI](https://github.com/Alexkkkkk/Nova/actions/workflows/ci.yml/badge.svg)](https://github.com/Alexkkkkk/Nova/actions/workflows/ci.yml)
[![Release](https://github.com/Alexkkkkk/Nova/actions/workflows/release.yml/badge.svg)](https://github.com/Alexkkkkk/Nova/actions/workflows/release.yml)
[![Latest release](https://img.shields.io/github/v/release/Alexkkkkk/Nova?display_name=tag)](https://github.com/Alexkkkkk/Nova/releases)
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
- 🔌 **Панель Connectors**: «Add connectors» / «Manage connectors» и список коннекторов; реально подключён GitHub, остальные помечены как недоступные в офлайн-сборке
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

`LocalAiEngine` — встроенный детерминированный fallback (шаблоны + regex), который гарантирует
ответ даже без модели. Для настоящего локального inference в приложении теперь можно открыть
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

**Nova** is a native Android client (Kotlin + Jetpack Compose) with a local-only AI layer.

Features: local inference, Room-backed conversation history, dark/light/system theme, voice input,
Markdown rendering, encrypted local storage, GitHub-Releases auto-update, and CI that
builds a debug APK on every push plus a signed release on `v*` tags. Nova can also create or update a
single file in a GitHub repository as a commit using a user-provided fine-grained token stored in
Android encrypted preferences. The code editor can be prefilled from the latest assistant reply for review before publishing.

The repository also contains an experimental PyTorch PROTEUS dynamic-LoRA training package at
`training/proteus/`. It is not currently wired into Android inference; see [`docs/proteus.md`](docs/proteus.md).

```bash
git clone https://github.com/Alexkkkkk/Nova.git
cd Nova
./gradlew assembleDebug   # requires JDK 17 + Android SDK 37
```

Nova runs fully on-device: external AI providers (Base URL, API key, OpenAI-compatible servers)
have been removed from the app. On-device inference runs a bundled Qwen2.5-1.5B Q4_K_M GGUF model
(~1 GB, `nova-model.gguf`) through llama.cpp — no network, no API key. It is copied from the APK
into internal storage on first use, and the app falls back to the deterministic `LocalAiEngine`
(templates + regex) if the model fails to load. Initialize the llama.cpp submodule before building
(`git submodule update --init`, then `./gradlew assembleDebug`) — see the «Сборка» / Build section
above. Building requires JDK 17 and Android SDK Platform 37; CI runs Python and Android unit
tests, lint, and a debug APK build before changes are accepted.

---

## Лицензия / License

Проект распространяется по лицензии MIT — см. [LICENSE](LICENSE).
Released under the MIT License — see [LICENSE](LICENSE).

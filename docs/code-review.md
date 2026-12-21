# Аудит репозитория Nova (v0.3.6)

> **Архивный снимок, не описание текущей ветки.** Анализ относится к коммиту
> `68ab466` и версии `v0.3.6`; после него архитектура локального inference,
> JNI, автообновления и модельного каталога существенно изменилась. Для текущего
> состояния см. [README](../README.md) и [llama.cpp provenance](llamacpp-engine.md).

Технический разбор кодовой базы: что реально работает, где границы возможностей
и какие места стоит улучшить. Документ составлен по фактическому чтению файлов
репозитория (Kotlin-исходники, Python-каталог `training/`, CI-конфигурация, docs).

---

## 1. Краткое резюме

| Параметр | Значение |
| --- | --- |
| Версия | 0.3.6 (коммит `68ab466`) |
| Файлов в репозитории | 97 (без `.git`), ~1.7 МБ |
| Kotlin-код приложения | ~2414 строк в 10 файлах |
| Python-код обучения | `training/` + `tests/` + `scripts/` |
| Лицензия | MIT |
| Сборка | Gradle 9.9.4, AGP 9.5.3, KSP 2.3.15, JDK 17 |
| SDK | `compileSdk 37`, `minSdk 26`, `targetSdk 35` |

**Главный вывод:** Nova — это качественно сделанный **клиент** к LLM, а не
обученная модель. Внутри APK нет весов и нет механизма обучения. «Автономный
AI-слой» (`LocalAiEngine`, 73 строки) — детерминированный набор шаблонных ответов.
Обучение живёт отдельно, в `training/`, и запускается вручную на компьютере.

---

## 2. Верхнеуровневая архитектура

```
┌──────────────────────────────────────────────┐
│  MainActivity.kt (389)                       │
│  Compose + автообновление + разрешения       │
└───────────────┬──────────────────────────────┘
                │
┌───────────────▼──────────────────────────────┐
│  ui/NovaApp.kt (802)                         │
│  Drawer · чат · ввод · Settings · GitHub     │
└───────────────┬──────────────────────────────┘
                │ StateFlow
┌───────────────▼──────────────────────────────┐
│  viewmodel/ChatViewModel.kt (277)            │
│  оркестрация: БД → сеть/локально → БД        │
└───┬───────────────┬───────────────┬──────────┘
    │               │               │
┌───▼─────┐  ┌──────▼──────┐  ┌─────▼────────┐
│ Room    │  │ OpenAiClient│  │ LocalAiEngine│
│ (v2)    │  │ (SSE, 90)   │  │ (AiEngine)   │
└─────────┘  └─────────────┘  └──────────────┘
    │
┌───▼──────────────────────────────────────────┐
│  SettingsRepository (EncryptedSharedPrefs)   │
│  ThemeRepository (DataStore)                 │
│  AutoUpdater (449) + PackageInstallReceiver  │
│  GitHubClient (154)                          │
└──────────────────────────────────────────────┘
```

Разделение ответственности выдержано: UI не знает о сети, ViewModel не знает о
Compose, слой AI спрятан за интерфейсом `AiEngine`.

---

## 3. Android-приложение

### 3.1 `viewmodel/ChatViewModel.kt`

Поток одного сообщения:

```
текст → создать диалог (если новый) → записать user в Room → touch(updatedAt)
      → прочитать историю из Room
      → [A] usesConfiguredEndpoint() → OpenAiClient.stream (Dispatchers.IO)
      → [B] иначе                    → LocalAiEngine.generate (Dispatchers.Default)
      → если стрим пуст → локальный fallback
      → записать assistant в Room → сбросить streaming/busy
```

`messages` собирается через `flatMapLatest` — при смене чата подписка на Room
корректно отменяется, утечек нет.

Выбор режима:

```kotlin
fun usesConfiguredEndpoint(): Boolean =
    settings.hasApiKey || settings.baseUrl != SettingsRepository.DEFAULT_BASE_URL
```

`DEFAULT_BASE_URL = "https://api.deepseek.com/v1"`. Следствия:

- пустой ключ + дефолтный URL → локальный режим;
- любой ключ → сетевой режим;
- смена Base URL без ключа → сетевой режим **без** заголовка `Authorization`
  (нужно для vLLM / SGLang / LM Studio, которые отвергают пустой Bearer).

### 3.2 `ai/LocalAiEngine.kt`

Полный движок — ветвление по ключевым словам:

| Триггер | Ответ |
| --- | --- |
| `привет / здравствуй / hello / hi` | приветствие |
| `кто ты / что ты умеешь / что можешь` | описание возможностей |
| `план / шаг / сделать` | `planResponse` — 5 шагов |
| `объясни / что такое / как работает` | `explanationResponse` |
| `идея / придум` | шаблон идеи |
| иначе | `genericResponse` |

`genericResponse` подставляет текст запроса в шаблон «укажите цель, ограничения и
формат ответа». Именно поэтому фраза «Обучись отвечать быстрее» даёт ответ
«Я обработал запрос в автономном режиме…» — она не попала ни в одну ветку.

**Отсюда важный вывод для UX:** запросы вида «обучись», «запомни», «стань умнее»
не могут ничего изменить. В `LocalAiEngine` нет параметров, градиентов и
сохранения состояния — это чистый `when`. Ожидание «обучения» вводит
пользователя в заблуждение, и это стоит либо исправить поведением, либо честно
переименовать режим в UI (например, «офлайн-заготовки»).

### 3.3 `network/OpenAiClient.kt`

Минималистичный SSE-клиент на OkHttp, без Retrofit:

- `readTimeout(0)` — иначе стрим обрывается по таймауту;
- `Authorization` добавляется только при непустом ключе;
- разбор построчно: `data:` → `JSONObject` → `choices[0].delta.content`, стоп по ``;
- некорректные строки пропускаются без падения.

### 3.4 `update/AutoUpdater.kt` (449 строк)

Самая насыщенная часть приложения:

| Механизм | Реализация |
| --- | --- |
| Проверка | `GET /repos/Alexkkkkk/Nova/releases/latest` |
| Сравнение версий | `compareVersions` + `parseVersion` (числовое, не строковое) |
| Лимит размера | `MAX_APK_SIZE_BYTES = 100 MiB` |
| Отмена | `DownloadControl.attach/detach/cancel` |
| Прогресс | `DownloadProgress(downloadedBytes, totalBytes)` |
| Верификация | `verifyApk` → `sameSigner(installed, archive)` — сверка подписи |
| Установка | `PackageInstaller` + `PackageInstallStatusReceiver` |
| Диагностика | `installFailureMessage`, `longVersionCode` |

Сверка подписи (`sameSigner`) критична: без неё Android отклонил бы установку,
и именно поэтому в `CONTRIBUTING.md` требуется единый ключ для debug и release.

Замечание: `REPO` захардкожен как `"Alexkkkkk/Nova"`, поэтому форк не сможет
обновляться со своих релизов без правки кода.

### 3.5 `network/GitHubClient.kt`

Прямой REST-клиент (без SDK): `verifyToken` → `GET /user`; `commitFile` →
`GET /contents/{path}` (получить `sha`) → `PUT` с base64. Защита: лимит 1 MiB,
валидация пути (`..`, `.`, пустые сегменты), кодирование сегментов и query.

Ограничения: только один файл за один коммит, нельзя создать репозиторий или PR.

### 3.6 Хранение

- **Room** (`version = 2`): `ConversationEntity`, `MessageEntity`, `ForeignKey`
  с `CASCADE`, индекс по `conversationId`, честная `MIGRATION_1_2` (без потери данных).
- **EncryptedSharedPreferences** (AES-256-GCM): при нечитаемом Keystore после
  восстановления из бэкапа приложение удаляет **только** зашифрованные prefs,
  база чатов остаётся целой — правильное поведение вместо краша.
- **DataStore**: режим темы `SYSTEM / LIGHT / DARK`.

---

## 4. Python: обучение собственной модели

### 4.1 `training/nova_lm.py`

| Компонент | Деталь |
| --- | --- |
| `ByteTokenizer` | UTF-8 byte-level, `vocab_size = 260`, `PAD/BOS/EOS/UNK = 0..3`, байт → `byte + 4`; unknown-токена не существует |
| `ModelConfig` | 6 слоёв, 6 голов, 384 эмбеддинга, `block_size = 512` |
| `RMSNorm` | `w · x · rsqrt(mean(x²) + ε)` |
| `RotaryEmbedding` | RoPE, `base = 10000`, учитывает `start`-позицию |
| `CausalSelfAttention` | поддержка `past` (KV-cache) |
| `SwiGLU` | гейт-FFN вместо GELU-MLP |
| `TransformerBlock` | pre-norm + residual, возвращает `present` |
| `NovaLanguageModel` | tied embeddings (`lm_head.weight is token_embedding.weight`) |

`generate()` использует KV-cache (не пересчитывает весь контекст), `top_k`,
`temperature` и `multinomial`. Масштаб честно указан в README — **~30M
параметров, учебная модель**, а не конкурент большим LLM.

### 4.2 `training/train.py`

AdamW (`lr = 3e-4`, `weight_decay = 0.1`), `CosineAnnealingLR(T_max = steps)`,
`clip_grad_norm_(1.0)`, split 90/10, метрики train/val loss + perplexity,
checkpoint с `model/config/optimizer/step/tokenizer="byte-v1"` — обучение можно
продолжить с места остановки.

### 4.3 Запуск

```bash
python -m venv .venv && . .venv/bin/activate
pip install -r training/requirements.txt

printf 'Nova учится на локальном корпусе. ' > data.txt

python -m training.train --data data.txt --steps 1000 --out checkpoints/nova.pt
python -m training.generate --checkpoint checkpoints/nova.pt --prompt 'Nova, ' --tokens 100
```

### 4.4 `training/mobile_profile.py`

Офлайн-оценка «влезет ли модель в телефон»:

```bash
python -m training.mobile_profile \
  --params 3000000000 --ram 8 --quant int4 --ctx 2048 \
  --layers 32 --kv-heads 8 --head-dim 128
```

Считает размер весов по `bits_per_weight`, KV-cache по слоям/головам и оставляет
резерв `--overhead 0.75` под Android. Ориентиры из `docs/mobile-inference.md`:
4 ГБ → 1–3B INT4 / ctx 512–1024; 8 ГБ → 3B INT4 / ctx 2048 — и всё равно
требуется измерение на устройстве.

---

## 5. Исследовательские ветки

### PROTEUS (`training/proteus/`)

8 модулей: `core`, `objectives`, `profile`, `train`, `inference`, `quantization`, `v2`.
Идея — динамическая маршрутизация и LoRA-патчи, генерируемые гиперсетью под запрос:

```python
class LayerImportanceRouter(nn.Module):
    def top_k_layers(self, query_emb, k=3): ...

class PatchHypernetwork(nn.Module):
    def forward(self, query_emb, layer_ids) -> list[dict[str, Tensor]]: ...

def dynamic_lora_patches(model, patches, *, target_path="self_attn.q_proj", alpha=None): ...
```

`dynamic_lora_patches` — контекстный менеджер с `forward_hook` и гарантированным
снятием хуков в `finally`. Хорошая деталь.

Статус по `docs/proteus.md`: **к Android не подключён**, GGUF не загружает,
fake-quant — симуляция в float, а не упакованный экспорт.

### SeedLM (`docs/seedlm.md`)

Гипотеза: не хранить веса, а генерировать их слой за слоем. Документ сам называет
цифры целевыми и требует сравнения с обычным INT4 по perplexity / TTFT / RAM
до любых публичных заявлений.

### Kimi K3 (`docs/kimi-k3.md`)

Это **не** «Kimi внутри приложения»: 2.8T параметров, 104B активных, MoE на 896
экспертов — в APK не влезает. В приложении только профиль подключения к своему
vLLM/SGLang-серверу (`http://10.0.2.2:8000/v1` для эмулятора).

---

## 6. CI/CD

### `ci.yml`

| Job | Содержимое |
| --- | --- |
| `python-tests` | Python 3.12, `pytest -q`, `compileall training scripts` |
| `android-tests` | JDK 17, `testDebugUnitTest lint assembleDebug`, артефакты lint + APK |
| `build` | агрегатор: падает, если любой из двух не `success` |

### `release.yml`

Только по тегу `v*`, с проверками: тег достижим из `main`, совпадает с
`versionName`, `versionCode` больше всех предыдущих (через
`scripts/check_release_version.py`), повторный прогон тестов и lint, затем
подписанный APK + SHA-256.

### `tests/`

Не заглушки, а проверки свойств:

- `test_nova_lm.py` — round-trip токенизатора на Unicode, **совпадение
  инкрементального KV-cache с полным causal forward**;
- `test_proteus.py` — формы и градиенты router/hypernetwork, per-item
  маршрутизация, снятие хуков, masked KL;
- `test_proteus_v2.py` — fake-quant: диапазон, identity-градиент STE,
  per-example scale, ContextCompiler с padding-маской;
- `test_release_version.py` — парсинг тегов, отказ невалидным, рост `versionCode`.

---

## 7. Слабые места

| Наблюдение | Почему важно |
| --- | --- |
| «AI-слой» = `if/else` | Пользователь ждёт обучения — получает шаблон; стоит переименовать режим в UI |
| Тихий fallback на локальный ответ при сетевой ошибке | Пользователь не понимает, что сервер не ответил; ошибка уходит в отдельный баннер |
| Нет системного промпта | Нельзя задать роль / язык / формат ответа — самая частая потребность |
| `ru-RU` захардкожен в голосовом вводе | Не работает для другого языка (в roadmap — локализация) |
| Markdown рендерится целиком на каждом дельте | На длинных ответах возможны рывки; нужен потоковый рендер |
| `REPO` захардкожен в `AutoUpdater` | Форк не обновится со своих релизов |
| PROTEUS / SeedLM не связаны с Android | Документы это признают прямо; не стоит воспринимать как готовый локальный инференс |

---

## 8. Предлагаемые задачи

1. **`LlamaCppEngine : AiEngine`** — JNI-биндинг к llama.cpp, один
   lifecycle-scoped worker. Остальной код не меняется: интерфейс уже есть,
   достаточно заменить `private val localEngine: AiEngine = LocalAiEngine()`.
2. **Осмысленный `LocalAiEngine`** — добавить ветку «обучись / запомни»,
   которая честно объясняет, что локальный слой не обучается, и показывает
   команду запуска обучения.
3. **Системный промпт + профили моделей** — из roadmap, минимальная правка
   `OpenAiClient` и `SettingsDialog`.
4. **Экспорт / импорт диалогов** — `ChatDao` уже отдаёт всё нужное, нужен
   сериализатор и `SAF` (`ACTION_CREATE_DOCUMENT`).
5. **Потоковый Markdown** — батчить дельты по ~50 мс перед `markwon.setMarkdown`.
6. **КОНФИГ обновлений** — вынести `REPO` в `BuildConfig` или настройки.

---

## 9. Как собрать и проверить

```bash
# клонировать
git clone https://github.com/Alexkkkkk/Nova.git && cd Nova

# тесты Python (torch ставится с CPU-индекса)
python -m venv .venv && . .venv/bin/activate
pip install -r requirements-test.txt
pip install --index-url https://download.pytorch.org/whl/cpu -r training/requirements.txt
python -m pytest -q

# APK (нужны JDK 17 + Android SDK Platform 37)
./gradlew assembleDebug   # app/build/outputs/apk/debug/app-debug.apk

# релиз
git tag v0.3.7 && git push origin v0.3.7
```

---

## 10. Замечание по безопасности

Токен GitHub, использованный для клонирования, **не хранится** в этом
репозитории: он не записан в `.git/config`, не попадал в коммиты и не встречается
в рабочем дереве (проверено `grep` по `ghp_` / `github_pat_`).

Любой токен, опубликованный в переписке или логах, следует считать
скомпрометированным и отозвать:
<https://github.com/settings/tokens>.

---

*Документ подготовлен по состоянию коммита `68ab466` (v0.3.6).*

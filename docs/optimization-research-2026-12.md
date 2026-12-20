# Оптимизация Nova на Xiaomi 2201117TG

## Вывод

Основная причина низкой скорости — сочетание модели Qwen2.5-1.5B и бюджетного Snapdragon 680, а не только `batch=512`. Устройство `2201117TG` идентифицируется как Redmi Note 11 с Qualcomm SM6225/Snapdragon 680. Qualcomm указывает для SM6225 octa-core Kryo 265 CPU и Adreno 610 GPU. Llamatik при этом запускает модель в CPU-only режиме, поэтому 1,5B-модель обрабатывается на сравнительно слабом мобильном CPU.

Следующий шаг должен быть не очередным изменением одного значения, а коротким A/B-тестом четырёх конфигураций с фиксацией `firstChunkMs`, `elapsedMs`, `process PSS` и `tok/s`. Наиболее вероятное практическое решение для этого устройства — сделать Qwen2.5-0.5B основной моделью, а 1.5B оставить как экспериментальный режим.

## Что подтверждено источниками

### Аппаратная платформа

Модель `2201117TG` соответствует Redmi Note 11 4G и Snapdragon 680/SM6225 в справочниках устройств:

- [PhoneDB: Xiaomi Redmi Note 11 4G 2201117TG](https://phonedb.net/index.php?m=device&id=19702&c=xiaomi_redmi_note_11_4g_premium_edition_global_dual_sim_td-lte_128gb_2201117tg__xiaomi_spes)
- [Qualcomm Snapdragon 680 product brief](https://www.qualcomm.com/content/dam/qcomm-martech/dm-assets/documents/product_brief_-_snapdragon_680_4g_mobile_platform.pdf)

Qualcomm перечисляет Kryo 265 octa-core CPU, Adreno 610 и Hexagon 686. В product brief Qualcomm не раскрывает точное распределение ядер по кластерам. Для настройки приложения нужно получить фактические частоты и topology через ADB, а не выводить их из названия устройства.

### Параметры Llamatik

Официальная документация Llamatik подтверждает следующие свойства:

- `batchSize` влияет прежде всего на prompt processing/prefill;
- большие значения могут повысить throughput длинного prompt, но требуют больше памяти;
- `contextLength`, `useMmap`, `flashAttention` и `batchSize` требуют reload модели;
- `numThreads` на мобильном устройстве следует начинать с числа performance cores;
- `gpuLayers=-1` может использовать GPU только при наличии соответствующего backend и сборки.

Источники:

- [Llamatik generation parameters](https://docs.llamatik.com/guides/generation-parameters/)
- [Llamatik README/API](https://github.com/llamatik/Llamatik/blob/main/README.md)

В текущем Nova `gpuLayers=0`, поэтому Adreno 610 не участвует в генерации. Документация Llamatik отдельно предупреждает, что Vulkan/CUDA не включены в готовые Maven Central artifacts. Простая смена Kotlin-параметра не добавит GPU-ускорение.

### llama.cpp и Android-сборка

Upstream llama.cpp рекомендует не завышать число потоков: при oversubscription скорость может падать, поэтому нужно начинать с одного потока и увеличивать число до точки насыщения. Android-документация рекомендует portable `arm64-v8a` build и не форсировать глобальный `-march`.

Nova уже включает `GGML_CPU_KLEIDIAI=ON` для `arm64-v8a`, поэтому первым делом менять CMake наугад не нужно. Надо подтвердить в native build info, что используется именно реальная llama.cpp-библиотека и arm64 APK, а не stub или неподходящий ABI.

Источники:

- [llama.cpp performance troubleshooting](https://raw.githubusercontent.com/ggml-org/llama.cpp/master/docs/development/token_generation_performance_tips.md)
- [llama.cpp Android build guide](https://raw.githubusercontent.com/ggml-org/llama.cpp/master/docs/android.md)
- [llama.cpp Android performance discussion](https://github.com/ggml-org/llama.cpp/discussions/14356)

## Что означает текущий лог

Лог показывает `firstChunkMs=32–39 s` при входе примерно 53–127 токенов и `threads=4`. После первого чанка скорость составляет около 1–1,3 токена/с. Для Snapdragon 680 с Qwen2.5-1.5B Q4_K_M это похоже на предел CPU-профиля или неудачную native-сборку, а не на зависание callback.

Проверять нужно две отдельные части:

1. **Prefill:** время до первого токена. Главные параметры — `batchSize`, prompt length, tokenizer, SIMD kernels и потоки batch decode.
2. **Decode:** скорость после первого токена. Главные параметры — модель, quantization, число потоков, CPU affinity и thermal throttling.

`contextLength=2048` сам по себе не означает, что каждый запрос обрабатывает 2048 токенов. Он увеличивает размер KV-cache и memory pressure. Поэтому его снижение полезно для памяти, но не объясняет 32 секунды без проверки фактического prompt и native timings.

## Приоритетный план решения

### P0. Подтвердить устройство и native build

Добавить в диагностику следующие значения:

```text
Build.HARDWARE
Build.BOARD
Build.SOC_MANUFACTURER
Build.SOC_MODEL
Runtime.availableProcessors()
ABI из Build.SUPPORTED_ABIS
llama_print_system_info()
```

Через ADB снять topology:

```bash
adb shell getprop ro.product.model
adb shell getprop ro.board.platform
adb shell getprop ro.soc.manufacturer
adb shell getprop ro.soc.model
adb shell cat /sys/devices/system/cpu/possible
adb shell 'for f in /sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq; do printf "$f "; cat "$f"; done'
adb shell 'dumpsys thermalservice'
```

Цель — исключить неправильную идентификацию SoC, запуск armeabi-v7a вместо arm64-v8a, stub-сборку и отсутствие оптимизированных kernels.

### P0. Выполнить минимальный A/B benchmark

Для одного и того же prompt после cold start процесса сравнить:

| Тест | Threads | Context | Batch | Назначение |
|---|---:|---:|---:|---|
| A | 1 | 1024 | 64 | исключить oversubscription |
| B | 2 | 1024 | 128 | вероятный CPU baseline |
| C | 4 | 1024 | 128 | текущий оптимизированный baseline |
| D | 4 | 1024 | 64 | проверить снижение batch |
| E | 6 | 1024 | 128 | контроль, обычно может ухудшить результат |

Для каждого теста сохранить `firstChunkMs`, `elapsedMs`, output tokens, `tok/s`, PSS до/во время/после и thermal status. Менять одновременно только один параметр.

Профиль `context=1024/batch=128` уже внесён в Nova. Следующим изменением в коде лучше не фиксировать `threads=6`: на Snapdragon 680 это нужно доказать измерением.

### P1. Переключить модель по классу устройства

Для Snapdragon 680 основной кандидат — Qwen2.5-0.5B Q4_K_M. В репозитории уже есть модельный профиль 0.5B. На устройстве с ограниченным CPU она уменьшит вычисления во всех слоях и обычно даст больший эффект, чем настройка `batch` на 1.5B.

Рекомендуемая политика:

- Snapdragon 680 / 4 ГБ RAM: 0.5B по умолчанию, context 512–1024;
- Snapdragon 680 / 6–8 ГБ RAM: 0.5B по умолчанию, 1.5B как ручной режим;
- Snapdragon 8-й серии или современный big-core SoC: отдельный профиль 1.5B.

### P1. Оставить MTP выключенным до отдельного замера

MTP включается только при `repack.allowRepack`. В текущем коде это связывает speculative decoding с memory budget, хотя эти решения независимы. На бюджетном CPU MTP может помочь decode, но может увеличить память и время загрузки. Сначала сравнить `mtp=false` и `mtp=true` на одинаковом prompt и ограниченном `draftLen=2/3`.

### P1. Проверить GPU backend отдельно

Adreno 610 поддерживает Vulkan 1.1 по Qualcomm brief, но текущий Llamatik Maven artifact не включает Vulkan/CUDA автоматически. GPU-путь имеет смысл только как отдельная native-сборка Llamatik/llama.cpp с Vulkan и тестом `gpuLayers=-1`.

Не следует включать GPU-флаги в рабочий профиль до проверки:

- фактической загрузки Vulkan backend в logcat;
- GPU memory и PSS;
- first token latency;
- стабильности на Android 13.

### P2. Исправить native fallback для честного benchmark

В `app/src/main/cpp/llamacpp_jni.cpp` fallback создаёт `llama_context_params`, задаёт `n_ctx` и потоки, но не задаёт `n_batch` явно. Для benchmark нужно явно установить batch-параметр и логировать его. Иначе Kotlin-профиль `batch=128` применяется к Llamatik, но не к JNI fallback.

Также стоит логировать native timings вокруг:

```text
llama_model_load_from_file
llama_tokenize
первый llama_decode(prompt)
первый llama_decode(token)
```

Это разделит время загрузки модели, tokenization, prefill и decode. Без этого сравнение Llamatik и JNI остаётся неоднозначным.

## Решение, которое следует принять сейчас

1. Считать `2201117TG` Snapdragon 680 и убрать из аудита предположение о Xiaomi 12/Snapdragon 8 Gen 1.
2. Оставить `context=1024`, `batch=128`, `maxTokens=256` как безопасный baseline.
3. Добавить тест `threads=1/2/4/6` и выбрать победителя по `firstChunkMs` и decode tok/s.
4. Проверить APK ABI и native system info.
5. Если 1.5B остаётся около 1 токена/с, не пытаться лечить это только batch-настройкой: сделать Qwen2.5-0.5B профилем по умолчанию.
6. Исследовать Vulkan только отдельной веткой после CPU benchmark.

### Источники

- [Qualcomm Snapdragon 680 brief](https://www.qualcomm.com/content/dam/qcomm-martech/dm-assets/documents/product_brief_-_snapdragon_680_4g_mobile_platform.pdf)
- [PhoneDB device identification](https://phonedb.net/index.php?m=device&id=19702&c=xiaomi_spes)
- [Llamatik generation parameters](https://docs.llamatik.com/guides/generation-parameters/)
- [Llamatik README](https://github.com/llamatik/Llamatik/blob/main/README.md)
- [llama.cpp Android guide](https://raw.githubusercontent.com/ggml-org/llama.cpp/master/docs/android.md)
- [llama.cpp performance troubleshooting](https://raw.githubusercontent.com/ggml-org/llama.cpp/master/docs/development/token_generation_performance_tips.md)
- [llama.cpp Android performance discussion](https://github.com/ggml-org/llama.cpp/discussions/14356)

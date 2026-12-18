# Исследование: память и качество для разных AI-моделей

## Главный вывод

Универсального «лучшего кванта» не существует. Для любой модели нужно измерять конфигурацию как тройку:

```text
(peak_RSS, quality_score, tokens_per_second)
```

Размер файла — только нижняя граница оценки и не равен пиковому RSS: на него влияют KV-cache, runtime, mmap/repack, временные буферы и backend.

## Исследованные направления

### 1. Importance-aware quantization

Официальный инструмент `llama.cpp` `llama-imatrix` строит importance matrix на калибровочном корпусе и поддерживает `--dkl-probe`. Delta-KL показывает, какие тензоры сильнее всего меняют распределение следующего токена при понижении точности. Практическое решение: оставить чувствительные embeddings, norms, attention и output head в более высокой точности, а менее чувствительные FFN-тензоры сжать сильнее.

Источник: [llama.cpp imatrix README](https://github.com/ggml-org/llama.cpp/blob/master/tools/imatrix/README.md).

### 2. AWQ/GPTQ/SmoothQuant как калибровка, а не обещание

Сравнительное исследование post-training quantization показывает, что при W4/A8 AWQ обычно сохраняет качество лучше на ряде задач, чем простое round-to-nearest; но результаты зависят от модели, датасета и метрики. Поэтому Nova не должна переносить качество одной модели на другую: нужен общий calibration/evaluation harness.

Источник: [Post Training Quantization of Large Language Models with ...](https://arxiv.org/html/2405.07135v2).

### 3. KV-cache и context

KV-cache растёт линейно с `layers × context × kv_heads × head_dim × batch`. Уменьшение context часто даёт более предсказуемую экономию, чем экстремальное сжатие весов. Для каждого устройства следует применять адаптивную лестницу context и измерять peak RSS, TTFT и tok/s.

### 4. Runtime/backend

LiteRT и LiteRT-LM предлагают отдельные CPU/GPU/NPU пути и accuracy-safe quantization, но память нужно измерять на целевом устройстве: один и тот же файл может иметь разные RSS на CPU, GPU и NPU.

Источник: [Google AI Edge LiteRT samples](https://github.com/google-ai-edge/litert-samples).

## Универсальная политика Nova

1. Отбраковать конфигурации по жёсткому `peak_RSS` бюджету.
2. Отбраковать конфигурации ниже `quality_score` floor.
3. Из оставшихся выбрать максимальное качество, затем скорость, затем меньший RSS.
4. Хранить результаты измерений как профили, а не вычислять качество из размера файла.
5. Для новой модели сначала строить importance matrix на репрезентативном корпусе, затем сравнивать uniform quantization и mixed precision.
6. Любую новую конфигурацию проверять на одинаковом наборе промптов, одинаковом seed, одинаковом context и одинаковом backend.

Реализация политики: [`training/quality_memory_policy.py`](../training/quality_memory_policy.py).

## План экспериментов для любой модели

| Этап | Эксперимент | Метрики |
| --- | --- | --- |
| A | FP16/BF16 baseline | качество, RSS, tok/s |
| B | uniform INT4/IQ3/IQ2 | размер, RSS, качество |
| C | imatrix + importance quant | delta-KL, RSS, качество |
| D | KV int8/int4 и context 128/256/512/1024 | RSS, TTFT, tok/s |
| E | mmap/repack on/off | пик загрузки, OOM |
| F | CPU vs GPU/NPU backend | RSS по типам памяти, скорость |
| G | 20 диалогов и 10 cold-start циклов | стабильность, OOM, drift качества |

## Целевая функция

Для автоматического выбора можно использовать лексикографическую политику:

```text
maximize quality_score
subject to peak_RSS ≤ budget,
           quality_score ≥ floor,
           tok/s ≥ floor
then maximize tok/s and minimize peak_RSS
```

Это безопаснее, чем оптимизировать только размер файла или только скорость.

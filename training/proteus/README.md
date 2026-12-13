# PROTEUS — экспериментальное ядро dynamic-LoRA

Этот пакет помещает идею из приложенного прототипа в существующий Python-каталог обучения Nova. Он включает маршрутизатор слоёв, гиперсеть LoRA-патчей, per-example hooks, профилирование, CLI для teacher/student distillation и Python/Hugging Face reference inference.

**Статус: исследовательский training/inference prototype, не функция Android-приложения.** Здесь нет обученных весов PROTEUS и готового инференса GGUF/llama.cpp. Nova Android сейчас использует базовый `LocalAiEngine` либо OpenAI-compatible API; интеграция с локальным quantized runtime требует отдельной нативной реализации и проверенного формата адаптера.

## Установка и ограничения

Нужны Python 3.10+, PyTorch 2.2+ и Transformers 4.45+:

```bash
pip install 'torch>=2.2' 'transformers>=4.45'
```

Поддерживаемые контейнеры decoder-блоков: `model.model.layers` (например, Qwen/Llama), `model.transformer.h` и `model.gpt_neox.layers`. Готовые CLI `profile` и `train` пока рассчитаны на `model.model.layers`. По умолчанию LoRA применяется к `self_attn.q_proj`; для другого линейного слоя задайте `--target-path`. Размеры patch matrices определяются из выбранного target слоя.

Понадобятся два совместимых checkpoint: teacher и student с одинаковыми токенизатором, числом слоёв и скрытыми размерами, но студент должен действительно отличаться от учителя. Скрипт профиля передаёт эти модели в Hugging Face `from_pretrained`; для GGUF/IQ3 student нужен отдельный HF-совместимый quantized вариант — загрузка GGUF здесь **не реализована**. Если модель уже локально загружена, используйте `--local-files-only`.

## Данные и команды

Подготовьте локальный JSONL-файл: одна запись на строку, поле `text` или `instruction` (необязательно `input`). Скрипт не скачивает датасеты и не обращается к API самостоятельно.

```json
{"text": "Объясни, почему небо голубое."}
{"instruction": "Составь краткий план", "input": "Подготовка к экзамену"}
```

Профилирование сохраняет токены, pooled teacher embedding и masked hidden-state error как proxy важности слоёв:

```bash
python -m training.proteus.profile \
  --data prompts.jsonl \
  --teacher /models/qwen-teacher \
  --student /models/qwen-quantized-hf \
  --out profile_dataset.pt \
  --max-length 256 \
  --local-files-only
```

Обучение router/hypernetwork оптимизирует supervised router loss и настоящий token-level teacher-to-student KL после временного применения динамических patch hooks:

```bash
python -m training.proteus.train \
  --teacher /models/qwen-teacher \
  --student /models/qwen-quantized-hf \
  --profiles profile_dataset.pt \
  --out proteus-checkpoint \
  --epochs 1 --batch-size 2 --rank 4 --top-k 3 \
  --local-files-only
```

Для экспериментального v2 fake-quant режима используйте тот же CLI с `--fake-quant-bits 8`
или `--fake-quant-bits 4` (опционально `--quant-group-size 32` для INT4):

```bash
python -m training.proteus.train \
  --teacher /models/qwen-teacher \
  --student /models/qwen-quantized-hf \
  --profiles profile_dataset.pt \
  --out proteus-fake-int8 \
  --fake-quant-bits 8 \
  --local-files-only
```

Это **fake quantization**: при forward патчи округляются и деквантуются обратно во float,
а STE пропускает identity-gradient для обучения. Масштаб считается отдельно для каждого
примера batch; INT4 группирует плоские значения каждой матрицы и дополняет последнюю группу
только для расчёта. Чекпойнт остаётся обычными floating-point параметрами. Этот путь не
упаковывает INT4/INT8, не экономит память runtime и не доказывает поддержку NPU.
Конвертация и выполнение настоящих integer kernels/адаптеров здесь не реализованы.

Выходной каталог содержит `router.pt`, `hypernetwork.pt` и `config.pt`. После обучения можно запустить reference inference на Hugging Face student модели:

```bash
python -m training.proteus.inference \
  --checkpoint proteus-checkpoint \
  --prompt 'Объясни, почему небо голубое.' \
  --max-new-tokens 128 \
  --local-files-only
```

Выходные checkpoint-ы и profile dataset сериализуются `torch.save`. Загружайте только файлы, созданные вами или из доверенного источника.

## Что именно реализовано

- `core.py`: `LayerImportanceRouter`, `PatchHypernetwork`, freeze helper и context manager `dynamic_lora_patches`. Патчи поддерживают разные выбранные слои у элементов одного batch; hooks снимаются через `finally`.
- `objectives.py`: masked per-layer RMS-error proxy, masked mean query embedding и masked KL с температурой и стандартным `T²` масштабированием.
- `profile.py`: сравнение отдельных teacher/student forwards и сбор локального profile dataset.
- `train.py`: batched training loop с teacher KL.
- `inference.py`: загрузка обученных checkpoint-ов, маршрутизация prompt и dynamic hooks во время `model.generate()` на HF-модели.
- `quantization.py`, `v2.py`: симуляция signed INT8/INT4 патчей с per-example scale, STE, совместимая с динамическими hooks; отдельная маскируемая Context Compiler head.

`hidden_state_importance` намеренно является **proxy**, а не точным layerwise-разложением KL. Роутер обучается supervised proxy-метками, потому что top-k выбор дискретен; гиперсеть получает градиенты от task KL.

## Ограничения / следующие этапы

- Результат на HF не переносится автоматически на GGUF/IQ3: форматы квантизации и runtime разные. Не заявляйте подтверждение “INT3 + PROTEUS ≈ INT5”, пока сравнение не сделано на независимых prompts и целевом runtime.
- Проверьте perplexity, качество ответов, latency, peak RAM/VRAM и размер модели для baseline student, student + PROTEUS и более точной quantization. Зафиксируйте модель, tokenizer, context и среду.
- Текущий мобильный клиент не вычисляет PROTEUS embedding и не загружает эти checkpoints. Для Android потребуются совместимый native llama.cpp API через NDK/JNI, одинаковые tokenizer/embedding, экспортируемый/поддерживаемый runtime-адаптер, lifecycle и измерения на реальном устройстве.
- V2 fake-quant режим пока не имеет integer export, аппаратного backend или held-out benchmark; не заявляйте NPU-совместимость, ускорение, сжатие памяти или эквивалентность более точной quantization по одной лишь STE-симуляции.
- Context Compiler head — изолированный модуль без определённой supervision-задачи; CLI обучения пока его не оптимизирует.
- KV-generator и ранний выход из приложенной заметки намеренно не включены: предложенный пример не использует сгенерированный cache, не сохраняет корректные RoPE/позиционные данные и обходит обязательные causal mask/final norm конкретной HF-модели. Нужна отдельная model-specific реализация и проверка на held-out prompts до интеграции.
- До реализации этих частей UI Nova не должен объявлять PROTEUS inference доступным.

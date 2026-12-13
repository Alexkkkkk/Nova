# Nova Educational Model

Это учебный стек для собственной небольшой языковой модели. Он не использует API-ключи, внешние AI-сервисы или загрузку готовых моделей. Для запуска нужен только Python и локально установленный PyTorch.

## Что реализовано

- `ByteTokenizer` — воспроизводимый UTF-8 byte-level токенизатор без неизвестных токенов;
- decoder-only Transformer;
- causal self-attention;
- RoPE positional embeddings;
- RMSNorm;
- SwiGLU feed-forward блоки;
- локальный тренировочный цикл AdamW + cosine schedule + gradient clipping;
- train/validation loss, perplexity и сохранение checkpoint вместе с optimizer state;
- локальная генерация с temperature, top-k и KV-cache;
- офлайн-профиль памяти для мобильного запуска и выбора INT4/INT8/FP16;
- экспериментальный SeedLM memory profile для генеративных весов.

Конфигурация по умолчанию — 6 слоёв, 6 голов, 384 embedding dimensions, context 256/512. Это учебная модель порядка 30M параметров, а не конкурент больших LLM.

## Быстрый запуск

```bash
python -m venv .venv
. .venv/bin/activate
pip install torch
printf 'Nova учится на локальном корпусе. ' > data.txt
# Добавьте в data.txt собственный очищенный текст.
python -m training.train --data data.txt --steps 1000 --out checkpoints/nova.pt
python -m training.generate --checkpoint checkpoints/nova.pt --prompt 'Nova, ' --tokens 100
python -m training.mobile_profile --params 3000000000 --ram 8 --quant int4 --ctx 2048
python -m training.seedlm_profile --params 3000000000
```

Данные читаются только из указанного локального файла. Никаких сетевых запросов код обучения и инференса не выполняет.

## Эксперимент на CPU

Для первого запуска используйте небольшой корпус и уменьшите параметры командной строки в коде `ModelConfig` либо запускайте короткую проверку на 10–20 шагах. Для осмысленного обучения 30M модели нужна GPU; цель этого каталога — дать прозрачную реализацию всех этапов, а не скрыть их за библиотекой.

## Продолжение обучения

Checkpoint содержит веса модели, конфигурацию, состояние оптимизатора и номер шага. Для серьёзных экспериментов добавьте восстановление `optimizer`/`step` в `training/train.py`, фиксируйте хэш корпуса и не меняйте токенизатор после начала обучения.

Практические рекомендации для GGUF/MNN, mmap, chunked loading, KV-cache и Android находятся в
[`docs/mobile-inference.md`](../docs/mobile-inference.md).
Исследовательская схема генератора весов, якорных слоёв и двойной буферизации описана в
[`docs/seedlm.md`](../docs/seedlm.md). Профиль SeedLM оценивает память, но не обучает гиперсеть.

## Лицензии и данные

Используйте только корпус, на который у вас есть права. Не добавляйте в репозиторий персональные данные, секреты или большие бинарные датасеты.

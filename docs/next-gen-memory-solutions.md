# Новые технологические решения для памяти и качества AI-моделей

## Приоритет 1: KVmix-подобный mixed-precision KV

**Идея:** оценивать важность K/V-проекций по градиентной чувствительности и назначать разную битность по слоям и отдельно для K/V. Критические слои получают 3–4 bits, остальные 2 bits; недавние и pivotal tokens можно держать в более высокой точности.

**Почему это перспективно:** одинаковая битность для всех слоёв тратит память на малочувствительные tensors. В опубликованном KVmix описаны near-lossless конфигурации около 2.19 bit для K и 2.38 bit для V и до 4.9× сжатия KV, но эти цифры требуют независимой проверки на каждой модели.

Источник: [KVmix, arXiv:2506.08018](https://arxiv.org/html/2506.08018v3).

**Адаптация в Nova:**

1. офлайн-профайлер строит `importance[layer][K/V]`;
2. экспортирует profile JSON рядом с моделью;
3. runtime выбирает KV bit-width по профилю и memory budget;
4. качество проверяется на фиксированном calibration set.

**Статус:** реалистично как следующий native/runtime этап; формат GGUF и текущий Llamatik API нужно расширить.

## Приоритет 2: page-wise low-rank KV

**Идея:** разбить KV-cache на страницы и сжимать завершённые страницы локальным truncated SVD, оставляя sink и recent window плотными. В отличие от глобального SVD, каждая страница получает собственный low-rank basis.

PuzzleKV сообщает более 96% Full-KV performance примерно при 60% storage и более 93% при 18,7% storage с дополнительным INT4. Это исследовательские результаты на Qwen3/Llama, не гарантия для Qwen2.5 и Android.

Источник: [PuzzleKV, arXiv:2608.23843](https://arxiv.org/html/2608.23843v1).

**Адаптация в Nova:** начать с CPU reference implementation для context 512/1024; затем переносить факторизованное внимание в C++/NEON. Не пытаться реконструировать весь KV перед каждым token — нужна hybrid attention kernel.

**Статус:** высокий потенциал, но не быстрый Kotlin-only патч.

## Приоритет 3: low-rank projection / Palu

**Идея:** сжимать hidden dimension K/V через low-rank projection и восстанавливать представление на лету. Palu заявляет около 50% KV compression и совместимость с quantization.

Источник: [Palu, ICLR 2025](https://iclr.cc/virtual/2025/poster/29993).

**Адаптация:** использовать как альтернативный native backend для устройств с GPU; CPU-only Android требует benchmark, потому что декомпрессия может съесть выигрыш.

## Приоритет 4: Fourier / temporal basis KV

**Идея:** часть head dimensions имеет предсказуемую temporal динамику. Вместо хранения каждого значения сохранять коэффициенты Fourier-базиса, а sink/recent window держать dense.

FourierAttention сообщает близкое к исходной модели качество на LongBench/NIAH для проверенных Llama-моделей при компрессии KV; текущий kernel ориентирован на GPU.

Источник: [FourierAttention, EMNLP 2026](https://aclanthology.org/2026.emnlp-main.2162.pdf).

**Адаптация:** только после page-wise reference prototype; на Android CPU сначала сравнить стоимость FFT/реконструкции с обычным int4 KV.

## Приоритет 5: head-wise adaptive eviction

**Идея:** не выделять одинаковый cache budget всем attention heads. Heads с концентрированным вниманием могут хранить меньше tokens, а heads с распределённым вниманием получают больший budget.

Обзор KV-cache методов описывает Ada-KV, KIVI, ShadowKV и TailorKV как комбинации eviction, asymmetric quantization и CPU offloading.

Источник: [KV Cache Optimization Strategies survey, arXiv:2603.20397](https://arxiv.org/abs/2603.20397).

**Адаптация в Nova:** безопасный первый вариант — сохранять sink + recent window и применять head-wise top-k только в long-context режиме. Для context 512 выигрыш будет небольшим; основной эффект ожидается на 2K+.

## Приоритет 6: asymmetric K/V quantization

**Идея:** K и V имеют разные распределения. K лучше квантовать per-channel из-за outlier channels, V — per-token, чтобы ограничить ошибку отдельным токеном.

**Адаптация:** это наиболее доступный эксперимент после текущего Q4 KV; нужно добавить измерение perplexity/delta-KL и сравнить `K=per-channel, V=per-token` с uniform Q4.

## Что не следует считать решением

- размер GGUF не равен peak RSS;
- заявленные результаты на GPU нельзя переносить на Android CPU;
- 4-bit веса не гарантируют 4-bit KV;
- снижение context уменьшает KV, но не размер весов;
- zRAM/swap не заменяет корректный memory budget;
- «качество 89%» без описания baseline и benchmark не является универсальной метрикой.

## План адаптации Nova

1. **Сейчас:** добавить профили `model + backend + quant + context` и собирать peak RSS, TTFT, tok/s, quality score.
2. **Следом:** реализовать asymmetric KV reference path и сравнить его с uniform Q4.
3. **После измерений:** добавить importance profile по слоям и mixed-precision allocation.
4. **Эксперимент:** page-wise low-rank KV для context ≥ 1024.
5. **Только после CPU proof:** рассматривать Fourier/Palu native kernels.

Целевая функция остаётся:

```text
maximize quality
subject to peak_RSS <= budget,
           TTFT <= limit,
           tok/s >= floor
```

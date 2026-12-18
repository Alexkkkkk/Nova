# Математическая модель пикового RSS для Android-инференса

Этот документ уточняет исследование из [Issue #74](https://github.com/Alexkkkkk/Nova/issues/74). Цель модели — не обещать запуск, а отбраковывать конфигурации до теста на устройстве.

## Формула

Для запуска GGUF/LiteRT используем консервативную оценку:

```text
peak_rss = resident_weights + repack_buffer + kv_cache + runtime_android_reserve
safe_budget = (device_ram - runtime_android_reserve) × safety_fraction
```

Для `mmap` по умолчанию:

```text
resident_weights = model_file_size × resident_fraction
```

Пока нет измерения на конкретной файловой системе, `resident_fraction = 1.0`. Это исправляет прежнее опасное предположение `3/5`.

Если CPU backend выполняет repack для mmap-кванта:

```text
repack_buffer = model_file_size
```

Тогда пик весов может быть близок к двум размерам модели. `no_extra_bufts=true` или `use_mmap=false` могут убрать этот дополнительный буфер только если конкретная версия рантайма действительно поддерживает параметр.

KV-кэш:

```text
KV = 2 × layers × context × kv_heads × head_dim × bytes_per_value × batch
```

`2` — отдельные K и V. Формула учитывает контекст и batch явно; она не включает скрытые временные аллокации backend, поэтому запас обязателен.

Калькулятор: [`training/mobile_profile.py`](../training/mobile_profile.py).

## Расчёт для целевого устройства

Параметры: 1,5 GiB RAM, `context=512`, int8-подобный KV-кэш, safety fraction 0,90.

| Вариант | Файл | Резерв Android/runtime | Repack | Оценка пика | Безопасный бюджет | Вывод |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| Qwen2.5-1.5B IQ3_M | 777 MB | 0,50 GiB | нет | 1,230 GiB | 0,900 GiB | не проходит |
| Qwen2.5-1.5B LiteRT Q8 | 986 MB | 0,50 GiB | не применимо | 1,425 GiB | 0,900 GiB | не проходит консервативно |
| LiteRT/ GGUF 986 MB + repack | 986 MB | 0,50 GiB | 986 MB | 2,343 GiB | 0,900 GiB | не проходит |
| Qwen2.5-0.5B Q4_K_M | 398 MB | 0,25 GiB | нет | 0,624 GiB | 1,125 GiB | кандидат |

IQ3_M остаётся лучшим компромиссом среди 1.5B GGUF по качеству, но это не доказательство работоспособности на устройстве с 1,5 ГБ. Для такой проверки нужен реальный `dumpsys meminfo` и отключение repack, если оно создаёт второй буфер.

## Проверенные внешние данные

- [Qwen2.5-1.5B imatrix GGUF](https://huggingface.co/duyntnet/Qwen2.5-1.5B-Instruct-imatrix-GGUF) публикует размеры IQ3_M около 777 MB, Q3_K_M около 824 MB и Q4_K_M около 986 MB.
- [LiteRT Community Qwen2.5-1.5B](https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct) показывает на Samsung S25 Ultra для dynamic-int8 модель 1598 MB и peak RSS 1997 MB при CPU/1280 context, либо 1869 MB на GPU/4096 context. Эти цифры не переносятся напрямую на целевой телефон, но опровергают идею, что размер файла сам по себе равен RSS.
- [Qwen2.5-1.5B GGUF](https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF) и backend-документация должны использоваться для проверки конкретного файла и версии llama.cpp перед финальным выводом.

## Новая инженерная стратегия

1. До загрузки вычислять пик по формуле и показывать пользователю причину отказа.
2. Для GGUF сначала запрещать repack, если безопасный бюджет не покрывает второй буфер.
3. Ограничивать `context` до 512 на устройствах с низкой памятью.
4. При отказе автоматически выбирать Qwen2.5-0.5B Q4_K_M, а не пытаться загрузить 1.5B повторно.
5. Любое снижение `resident_fraction` разрешать только после калибровки по `adb shell dumpsys meminfo`; это параметр измерения, а не универсальная константа.

Расчёт реализован в Python без сети и проверяется тестами `training/tests/test_mobile_profile.py`.

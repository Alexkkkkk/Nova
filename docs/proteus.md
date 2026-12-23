# PROTEUS в Nova

PROTEUS — исследовательский эксперимент для проверки идеи выборочного восстановления качества quantized LLM: маршрутизатор выбирает слои, гиперсеть генерирует для выбранных слоёв LoRA-патчи. Его PyTorch-ядро находится в [`training/proteus/`](../training/proteus/).

Сейчас это **инструментарий для обучения и экспериментов с совместимыми Hugging Face causal LM**, а не подключённый inference engine приложения. Android-клиент Nova не загружает PROTEUS weights и не запускает динамические LoRA-патчи. Rule-based `LocalAiEngine` удалён из Android-приложения: если нативная модель не подключена, приложение сообщает об ошибке; внешний OpenAI-compatible backend работает как прежде.

Минимальный pipeline: выбрать отдельные teacher/student checkpoints с согласованной архитектурой; подготовить локальный JSONL набор; запустить `python -m training.proteus.profile` для профиля hidden-state error как proxy важности; запустить `python -m training.proteus.train` для обучения router по proxy labels и hypernetwork по token-level teacher/student KL. Затем сравнить student, student + PROTEUS и более точную quantization на независимом наборе данных. Команды, API и ограничения — в [`training/proteus/README.md`](../training/proteus/README.md).

Нельзя переносить результат PyTorch/HF напрямую на GGUF/IQ3 или Android: потребуются протестированный экспорт адаптера, одинаковая токенизация/эмбеддинг, native runtime API и измерения latency/RAM на реальном устройстве. До этого PROTEUS остаётся отдельным исследовательским модулем внутри репозитория Nova.

В v2 добавлена опциональная **fake-quant** симуляция INT8/INT4 для LoRA-патчей с per-example scale и STE; CLI включается через `--fake-quant-bits 8` или `--fake-quant-bits 4`. Forward всё ещё вычисляется float после деквантизации. Это не packed integer export, не NPU исполнение и не доказательство экономии памяти/ускорения. Проверки пока ограничены модульными тестами; аппаратная оценка и held-out benchmark не проводились.

Context Compiler head доступен как отдельный компонент, но не имеет обучающей цели и не включён в training CLI. Предложенный KV-generator/early-exit пример не включён: он не подставляет предсказанный KV в cache, не учитывает позиционные/RoPE данные и обходит model-specific mask/norm. Реальная реализация требует отдельного адаптера для конкретной архитектуры, cache integration и quality/latency validation.

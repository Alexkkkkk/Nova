# PROTEUS в Nova

PROTEUS — исследовательский эксперимент для проверки идеи выборочного восстановления качества quantized LLM: маршрутизатор выбирает слои, гиперсеть генерирует для выбранных слоёв LoRA-патчи. Его PyTorch-ядро находится в [`training/proteus/`](../training/proteus/).

Сейчас это **инструментарий для обучения и экспериментов с совместимыми Hugging Face causal LM**, а не подключённый inference engine приложения. Android-клиент Nova не загружает PROTEUS weights и не запускает динамические LoRA-патчи. Текущий `LocalAiEngine` остаётся автономной базовой реализацией; внешний OpenAI-compatible backend работает как прежде.

Минимальный pipeline: выбрать отдельные teacher/student checkpoints с согласованной архитектурой; подготовить локальный JSONL набор; запустить `python -m training.proteus.profile` для профиля hidden-state error как proxy важности; запустить `python -m training.proteus.train` для обучения router по proxy labels и hypernetwork по token-level teacher/student KL. Затем сравнить student, student + PROTEUS и более точную quantization на независимом наборе данных. Команды, API и ограничения — в [`training/proteus/README.md`](../training/proteus/README.md).

Нельзя переносить результат PyTorch/HF напрямую на GGUF/IQ3 или Android: потребуются протестированный экспорт адаптера, одинаковая токенизация/эмбеддинг, native runtime API и измерения latency/RAM на реальном устройстве. До этого PROTEUS остаётся отдельным исследовательским модулем внутри репозитория Nova.

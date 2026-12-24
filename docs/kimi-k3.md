# Kimi K3 в Nova

Nova поддерживает подключение к локальному OpenAI-совместимому серверу Kimi K3. Это **не означает**, что 2.8T-параметровые веса K3 помещаются в APK или запускаются на обычном Android-телефоне.

## Что официально открыто

Kimi K3 опубликован как open-weight модель под [Kimi K3 License](https://github.com/MoonshotAI/Kimi-K3/blob/main/LICENSE). Официальные характеристики: 2.8T общих параметров, около 104B активных параметров, MoE с 896 экспертами и контекст до 1 048 576 токенов. Для запуска Moonshot указывает vLLM, SGLang или TokenSpeed.

Связанные компоненты имеют отдельные лицензии и назначение:

- [MoonEP](https://github.com/moonshotAI/moonep) — MIT, распределение MoE между NVIDIA GPU; это серверная библиотека, не Android-компонент.
- [FlashKDA](https://github.com/MoonshotAI/FlashKDA) — MIT, CUDA-ядра Kimi Delta Attention; требует SM90+ и CUDA 12.9+, поэтому не подходит для обычного телефона.
- [AgentEnv](https://github.com/kvcache-ai/AgentEnv) — MIT, Linux/KVM-платформа для масштабного RL и агентных окружений; в APK не встраивается.

«Бесплатные веса» не означают бесплатный запуск: для K3 требуется мощная серверная GPU-инфраструктура, электроэнергия и дисковое пространство. Доступ к облачному Moonshot API также не является гарантированно бесплатным и требует отдельного ключа/тарифа.

## Подключение к Nova без внешнего API-ключа

1. Запустите Kimi K3 на своём сервере с официальным рецептом [vLLM](https://recipes.vllm.ai/moonshotai/Kimi-K3) или [SGLang](https://docs.sglang.io/cookbook/autoregressive/Moonshotai/Kimi-K3).
2. В Nova откройте **Настройки → Профиль локального Kimi K3**.
3. Для Android Emulator адрес `http://10.0.2.2:8000/v1` указывает на localhost компьютера. Для физического телефона замените его на LAN-адрес сервера, например `http://192.168.1.10:8000/v1`.
4. Сохраните настройки. API-ключ оставьте пустым только если ваш локальный сервер не требует авторизацию.

Профиль использует стандартный `/v1/chat/completions`. Пока профиль не выбран и URL остаётся стандартным, для чата требуется установленная локальная модель; шаблонный автономный ответ не подставляется.

## Что не добавляется в APK

Весы Kimi K3, vLLM, SGLang, MoonEP, FlashKDA и AgentEnv не включаются в Android-приложение: это многогигабайтная/серверная инфраструктура с CUDA, Linux и несколькими GPU. В APK добавлен только безопасный профиль подключения к **вашему** серверу. Исходный код Nova не копирует код Kimi и сохраняет MIT-лицензию Nova.

## Источники

- [Kimi K3 — официальный репозиторий](https://github.com/MoonshotAI/Kimi-K3)
- [Kimi K3 — официальные веса](https://huggingface.co/moonshotai/Kimi-K3)
- [Kimi K3 License](https://github.com/MoonshotAI/Kimi-K3/blob/main/LICENSE)
- [MoonEP](https://github.com/moonshotAI/moonep)
- [FlashKDA](https://github.com/MoonshotAI/FlashKDA)
- [AgentEnv](https://github.com/kvcache-ai/AgentEnv)

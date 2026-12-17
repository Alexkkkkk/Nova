# Nova Network

Nova Network — opt-in relay-сеть для обмена между клиентами Nova.

## Безопасные правила

- По умолчанию обмен выключен.
- В сеть можно отправлять только выбранные пользователем факты памяти, обезличенные обучающие примеры и сообщения выбранного канала.
- Сырые чаты, GitHub-токены, пароли, crash reports и локальные GGUF-файлы не отправляются.
- Клиент шифрует payload AES-256-GCM до отправки. Relay хранит только зашифрованный конверт и метаданные доставки.
- Приватная группа доступна только по invite-коду. Публичные каналы отделены от приватных групп.
- У каждого устройства отдельный deviceId; сервер не принимает произвольное имя пользователя как идентификатор.
- Владелец может отозвать устройство и удалить очереди сообщений.

## Режимы

1. **Private group** — приглашённые устройства, invite-код группы.
2. **Public channel** — добровольные публичные каналы.
3. **Hybrid** — одновременно приватные группы и публичные каналы.

## Протокол

Клиент отправляет `POST /v1/events`:

```json
{
  "eventId": "uuid",
  "networkId": "group-or-channel-id",
  "senderDeviceId": "device-id",
  "kind": "memory|training_example|message",
  "ciphertext": "base64",
  "nonce": "base64",
  "createdAt": 0
}
```

Relay не расшифровывает `ciphertext`. Получатель получает события через `GET /v1/events?networkId=...&after=...` и подтверждает доставку через `POST /v1/events/ack`.

## Запуск relay локально

```bash
cd network
npm install
NOVA_RELAY_PORT=8787 NOVA_RELAY_DB=./nova-network.json npm start
```

Для production использовать HTTPS reverse proxy, отдельный persistent volume и секрет `NOVA_ADMIN_KEY`. Relay рассчитан на горизонтальное расширение после замены JSON-хранилища на PostgreSQL/Redis.

## Telegram bot на VPS

Telegram не является хостингом: бот запускается на VPS и работает через Bot API polling.

```bash
sudo mkdir -p /opt/nova /var/lib/nova-network /etc/nova
sudo cp -r network /opt/nova/
sudo cp network/nova-*.service /etc/systemd/system/
sudo chmod 700 /var/lib/nova-network
sudo nano /etc/nova/nova-network.env
```

В `/etc/nova/nova-network.env` указывается только новый токен, полученный после отзыва старого:

```dotenv
TELEGRAM_BOT_TOKEN=NEW_TOKEN_FROM_BOTFATHER
NOVA_RELAY_URL=http://127.0.0.1:8787
NOVA_RELAY_PORT=8787
NOVA_RELAY_DB=/var/lib/nova-network/nova-network.json
```

```bash
sudo chmod 600 /etc/nova/nova-network.env
sudo systemctl daemon-reload
sudo systemctl enable --now nova-relay.service nova-network.service
curl http://127.0.0.1:8787/health
```

Никогда не помещай токен в Git, APK, логи или обычное сообщение чата.

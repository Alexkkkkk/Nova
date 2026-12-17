import process from 'node:process';

const token = process.env.TELEGRAM_BOT_TOKEN;
const relayUrl = (process.env.NOVA_RELAY_URL || 'http://127.0.0.1:8787').replace(/\/$/, '');
if (!token) throw new Error('TELEGRAM_BOT_TOKEN is required');
const api = `https://api.telegram.org/bot${token}`;
let offset = 0;

async function telegram(method, body = {}) {
  const response = await fetch(`${api}/${method}`, {
    method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body)
  });
  const result = await response.json();
  if (!result.ok) throw new Error(result.description || `Telegram ${method} failed`);
  return result.result;
}
async function send(chatId, text) { return telegram('sendMessage', { chat_id: chatId, text, disable_web_page_preview: true }); }
async function relayHealth() {
  try { const response = await fetch(`${relayUrl}/health`); return response.ok; }
  catch { return false; }
}
async function handle(message) {
  const chatId = message.chat?.id;
  const text = (message.text || '').trim();
  if (!chatId) return;
  if (text === '/start' || text === '/help') {
    return send(chatId, 'Nova Network Bot\n\n/status — состояние relay\n/network — информация о сети\n/help — список команд\n\nПередача данных включается только в приложении Nova и только после согласия пользователя.');
  }
  if (text === '/status') {
    return send(chatId, await relayHealth() ? 'Relay Nova Network работает.' : 'Relay Nova Network недоступен.');
  }
  if (text === '/network') {
    return send(chatId, 'Сеть Nova Network управляется из приложения Nova. Telegram не получает сырые чаты, токены, пароли или GGUF-модели.');
  }
  return send(chatId, 'Неизвестная команда. Используй /help.');
}

await telegram('setMyCommands', { commands: [
  { command: 'start', description: 'Запустить бота' },
  { command: 'status', description: 'Проверить relay' },
  { command: 'network', description: 'О сети Nova' },
  { command: 'help', description: 'Помощь' }
] });
console.log('Nova Telegram bot started');
while (true) {
  try {
    const updates = await telegram('getUpdates', { timeout: 50, offset, allowed_updates: ['message'] });
    for (const update of updates) { offset = update.update_id + 1; await handle(update.message); }
  } catch (error) {
    console.error(`Telegram polling error: ${error.message}`);
    await new Promise(resolve => setTimeout(resolve, 5000));
  }
}

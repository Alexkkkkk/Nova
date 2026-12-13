# Roadmap / План развития Nova

## v0.1 — каркас
- [x] Структура проекта
- [x] README (RU/EN)
- [x] Лицензия MIT
- [x] Базовый `.gitignore`

## v0.2 — Android-клиент
- [x] Чат с LLM через OpenAI-совместимый API (SSE-стриминг)
- [x] История диалогов (Room), список чатов, удаление
- [x] Тёмная / светлая / системная тема (DataStore)
- [x] Голосовой ввод (RecognizerIntent)
- [x] Markdown в ответах (Markwon)
- [x] Хранение ключа в EncryptedSharedPreferences
- [x] Логотип и иконки лаунчера
- [x] Автообновление из GitHub Releases
- [x] CI: сборка debug-APK на push/PR
- [x] Release: подписанный APK по тегу `v*`

## Инфраструктура репозитория
- [x] Шаблоны issue (bug / feature) и PR
- [x] Dependabot (Gradle + GitHub Actions)
- [x] `.editorconfig`, метки тем (topics), описание репозитория
- [x] `CONTRIBUTING.md`, `SECURITY.md`
- [ ] Защита ветки `main` (branch protection) после перехода на более строгий процесс
- [ ] Автоматическая проверка `./gradlew lint` в CI

## v0.3+ — идеи
- [ ] Системные промпты и профили моделей
- [ ] Экспорт / импорт диалогов
- [ ] Вложения (изображения, файлы)
- [ ] Потоковый рендеринг Markdown и подсветка кода
- [ ] Локализация EN / RU через ресурсы

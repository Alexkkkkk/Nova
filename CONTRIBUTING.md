# Как участвовать в разработке Nova

## Требования

- JDK 17
- Android SDK 35 (`compileSdk = 35`)
- Gradle берётся из wrapper — ставить отдельно не нужно

## Локальная сборка

```bash
git clone https://github.com/Alexkkkkk/Nova.git
cd Nova
./gradlew assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease   # без keystore собирается debug-ключом
```

Если `./gradlew` не запускается: `chmod +x gradlew` (на Windows — `gradlew.bat`).
Файл `local.properties` с путём к SDK создаётся локально и **не коммитится**.

## Ветки и коммиты

- Ветка от `main`: `feat/...`, `fix/...`, `chore/...`, `docs/...`
- Коммиты в стиле Conventional Commits: `feat: голосовой ввод в чате`, `fix: обрыв SSE-стрима`
- Один PR — одно логическое изменение; PR из форка или ветки в этом репозитории

## Перед PR

```bash
./gradlew assembleDebug     # должно собираться без ошибок
```

CI (`.github/workflows/ci.yml`) запускается автоматически на push и PR в `main`
и собирает debug-APK. Красный CI — блокер для мержа.

## Стиль кода

- Kotlin, официальный стиль (`kotlin.code.style=official`), отступ 4 пробела
- UI — только Jetpack Compose + Material 3, без XML-разметки экранов
- Сетевые вызовы и работа с БД — вне главного потока (`Dispatchers.IO`)
- Комментарии и пользовательские строки — на русском, идентификаторы — на английском

## Секреты

**Никогда** не коммитьте: API-ключи, `.jks` / `.keystore`, `keystore.properties`, `local.properties`, `.env`.
Ключ пользователя хранится только в `EncryptedSharedPreferences` на устройстве.
Для CI-секретов используйте Settings → Secrets and variables → Actions.

## Релиз

1. Поднять `versionCode` и `versionName` в `app/build.gradle.kts`
2. Смержить в `main`, затем:
   ```bash
   git tag v0.3.0
   git push origin v0.3.0
   ```
3. Workflow `Release` соберёт подписанный APK и опубликует его в GitHub Releases.
   Нужны secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

Для тестовой версии задайте prerelease-суффикс в `versionName` и теге, например
`0.3.0-beta.1` / `v0.3.0-beta.1`. Теги с `-` публикуются как GitHub prerelease;
теги без суффикса — как стабильный релиз.

APK всех версий подписывается одним и тем же ключом — иначе автообновление внутри приложения
не установится («Приложение не установлено»).

## Сообщения об ошибках

Используйте шаблоны в `.github/ISSUE_TEMPLATE/`. Приложите версию приложения, модель устройства
и шаги воспроизведения. Удаляйте из логов и скриншотов ключи API.

Уязвимости — не через публичные issues, см. [SECURITY.md](SECURITY.md).

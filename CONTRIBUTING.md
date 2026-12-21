# Как участвовать в разработке Nova

## Требования

- JDK 17
- Android SDK Platform 37 (`compileSdk = 37`; `targetSdk = 35`); при ручной установке —
  `sdkmanager "platforms;android-37.1"` (compileSdkMinor = 1)
- Gradle берётся из wrapper — ставить отдельно не нужно

## Локальная сборка

```bash
git clone https://github.com/Alexkkkkk/Nova.git
cd Nova
./gradlew assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease   # локальная release-сборка без CI-keystore не подписана
```

Если `./gradlew` не запускается: `chmod +x gradlew` (на Windows — `gradlew.bat`).
Файл `local.properties` с путём к SDK создаётся локально и **не коммитится**.

## Ветки и коммиты

- Ветка от `main`: `feat/...`, `fix/...`, `chore/...`, `docs/...`
- Коммиты в стиле Conventional Commits: `feat: голосовой ввод в чате`, `fix: обрыв SSE-стрима`
- Один PR — одно логическое изменение; PR из форка или ветки в этом репозитории

## Перед PR

```bash
python3 -m venv .venv
. .venv/bin/activate
python -m pip install -r requirements-test.txt
python -m pip install --index-url https://download.pytorch.org/whl/cpu -r training/requirements.txt
python -m pytest -q
./gradlew --no-daemon testDebugUnitTest lint assembleDebug
```

CI (`.github/workflows/ci.yml`) запускается автоматически на push и PR в `main`: Python pytest,
Android JVM unit tests, блокирующий lint и debug APK. Все обязательные проверки должны быть зелёными.
Автоматическое squash-слияние ограничено PR от Dependabot после успеха всех обязательных проверок
для того же commit. Обычные PR, включая PR автора репозитория, требуют отдельного решения после CI;
PR из форков и draft PR не сливаются автоматически. Изменения `.github/`, `SECURITY.md` и Gradle wrapper
также требуют ручной проверки.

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

1. Установить `versionName` точно в соответствии с тегом `vMAJOR.MINOR.PATCH` (либо prerelease, например `0.3.4-beta.1`) и поднять `versionCode` выше, чем у каждого предыдущего релиза.
2. Смержить коммит в `main`, затем создать и отправить тег:
   ```bash
   git tag vX.Y.Z
   git push origin vX.Y.Z
   ```
3. Workflow `Release` проверит принадлежность коммита `main`, соответствие версии и успешное прохождение Python/Android тестов и lint; затем соберёт подписанный APK и SHA-256 и опубликует GitHub Release.
   Нужны secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

Для тестовой версии задайте prerelease-суффикс в `versionName` и теге, например
`0.3.0-beta.1` / `v0.3.0-beta.1`. Теги с `-` публикуются как GitHub prerelease;
теги без суффикса — как стабильный релиз.

Release-APK подписывается CI-ключом из Secrets; debug-сборки — стандартным отладочным ключом
Android (`~/.android/debug.keystore`). Обновление релиза поверх установленной версии возможно
между release-сборками (общий release-ключ); поверх debug-сборки релиз не встанет — это ожидаемо.

> ⚠️ Debug-APK из CI-артефакта (`nova-debug-apk`) подписывается ephemeral-ключом раннера —
> каждый прогон даёт новый ключ, поэтому такой APK ставится только на чистое устройство или
> после удаления предыдущей версии. Для обновления поверх установленного используйте release-APK.

## Сообщения об ошибках

Используйте шаблоны в `.github/ISSUE_TEMPLATE/`. Приложите версию приложения, модель устройства
и шаги воспроизведения. Удаляйте из логов и скриншотов ключи API.

Уязвимости — не через публичные issues, см. [SECURITY.md](SECURITY.md).

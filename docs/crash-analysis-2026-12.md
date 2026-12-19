# Nova: анализ падений и диагностика

Дата анализа: 2026-12-19  
Репозиторий: `Alexkkkkk/Nova`  
Версия в репозитории: `v0.8.5`  
Устройство со снимка: Xiaomi 2201117TG, Android 13 / API 33, `arm64-v8a`  
Профиль на снимке: Qwen2.5 1.5B Q4_K_M, GGUF около 0,99 GB, context 2048.

## Вывод по снимку

На скриншоте проверка свободной памяти проходит: доступно около 2144 MB, расчётная потребность около 1544 MB, `low memory=false`. Это не доказывает безопасный запуск. `availMem` — память устройства, а не гарантированный бюджет процесса: в нём не видны полностью native heap, page faults mmap, allocator fragmentation, временный repack/MTP buffer и память драйвера.

Наиболее вероятные точки падения — native GGUF load/context creation или native generation. Kotlin `catch` не может перехватить `SIGSEGV`, `SIGBUS`, native allocator abort или процессный OOM. Ранее Debug также мог показывать `native=true` до фактического вызова `nativeInit`.

## Найденные причины

### P0: native crash не виден Kotlin

`llamacpp_jni.cpp` вызывает llama.cpp напрямую. Для повреждённого/неподдерживаемого GGUF, неудачного создания контекста или native OOM процесс может завершиться до `LlamaCppEngine` и `CrashReporter`. Поэтому обычный stack trace Java может отсутствовать.

### P0: активный mmap-файл перезаписывался при импорте

Импорт копировал новый GGUF прямо в `files/models/nova-model.gguf`, а native engine закрывался после копирования. Если llama.cpp уже отображал файл через mmap, это создавало риск SIGBUS/SIGSEGV и повреждения модели.

Исправлено: сначала закрывается runtime, затем файл копируется в `.part`, проверяется GGUF magic, старый файл удаляется, `.part` переименовывается в target.

### P0/P1: гонка повторной загрузки

Автозапуск и ручной выбор модели могли пересекаться. Два native runtime увеличивали пиковую память и оставляли старый JNI fallback без закрытия.

Исправлено: загрузка сериализуется через `Mutex`, старый JNI fallback закрывается перед заменой.

### P1: ложный статус JNI Ready

`nativeAvailable` означал только наличие `.so` и файла модели. Реальный `nativeInit` выполнялся лишь при первом сообщении, поэтому Debug мог сообщать, что native runtime запущен, хотя он ещё не создавался.

Исправлено: добавлен eager `probe()`, который создаёт native session во время инициализации. В `Ready` runtime попадает только после успешного probe.

### P1: причина падения терялась между перезапусками

Существующий crash handler сохранял Java stack trace, но не знал, на каком этапе была модель: загрузка файла, memory check, Llamatik, JNI, prompt или generation.

Исправлено: добавлен `RuntimeDiagnostics` с persistent breadcrumbs. Checkpoint пишется до каждого критического этапа и сохраняется в SharedPreferences. Следующий запуск сохраняет checkpoint предыдущего процесса, поэтому `app-start` его не стирает.

## Что теперь попадает в диагностику

Экран `Debug / диагностика` и локальный crash report содержат:

- последний checkpoint и checkpoint предыдущего процесса;
- этап (`initialize:memory-check`, `initialize:jni-load`, `generate:jni`, `generate:jni-fallback` и т. п.);
- текст причины;
- имя модели, context tokens;
- доступную память и process PSS на момент checkpoint;
- устройство, API, ABI, runtime/backend и состояние модели;
- Java stack trace, если процесс завершился обычным Kotlin/Java исключением.

Полный crash report по-прежнему записывается сначала локально и отправляется в GitHub только при подключённом пользователем GitHub token.

## Что остаётся для следующего device/native hardening этапа

1. Добавить безопасный GGUF metadata inspector: version, architecture, tensor metadata, declared file bounds и quantization до вызова llama.cpp.
2. В `llamacpp_jni.cpp` проверить `maxTokens`, число prompt tokens относительно context, sampler pointers и decode errors; защитить JNI boundary от C++ exceptions.
3. Сериализовать `generate/cancel/close` в `LlamatikEngine`: сначала отмена и ожидание callback, затем `shutdown`.
4. Сделать checksum/Content-Range validation скачиваемых моделей и fsync перед rename.
5. Для production рассмотреть отдельный inference process: SIGSEGV внутри llama.cpp не должен завершать UI-процесс.
6. Провести стресс-тест на реальном Xiaomi: 100 циклов load/generate/cancel/import, malformed GGUF, context 128/512/1024/2048 и генерация с emoji.

## Ограничение текущего анализа

В репозитории нет `logcat`, tombstone или native crash dump с устройства, поэтому точную строку, на которой уже произошёл конкретный вылет, нельзя утверждать статически. После установки сборки с breadcrumbs нужно открыть Debug после повторного запуска и прислать блок `previous process checkpoint`; для SIGSEGV дополнительно нужен `adb logcat`/`/data/tombstones`.

# Аудит Nexus Speak 1.10.9 (vc 62) — статус исправлений

Прогон исправлений от 2.12.2026, ветка main. Всё, что помечено «исправлено», изменено в этом прогоне и проверено сборкой `./gradlew compileDebugJavaWithJavac testDebugUnitTest`.

## Критично

1. **Локальный сервер в домашней сети не работает** — исправлено. `app/src/main/res/xml/network_security_config.xml`: `base-config cleartextTrafficPermitted="true"` (Android не умеет диапазоны IP, сеть доверенная, HTTPS не запрещён). README.md/README.en.md описывают решение, обещание 1.8.0 («http только для локальной сети») помечено обновлением 1.10.9.
2. **ShotTest — не тест, а генератор скриншота** — исправлено. `app/src/test/.../ShotTest.java`: тело под `Assume` (по умолчанию skipped, `./gradlew test` чистый); запуск — задача `./gradlew shots` (пробрасывает `nexus.shots` в тестовый JVM). Проверено: `testDebugUnitTest` — CoreTest 6/6, ShotTest skipped.

## Важно

3. **READ_CALL_LOG не описан в README** — исправлено. README.md («Кто звонит», раздел «Разрешения»), README.en.md.
4. **READ_CALL_LOG привязан к READ_PHONE_STATE** — исправлено. Оба разрешения запрашиваются вместе в `SettingsActivity` (включение «Называть, кто звонит» и автоответчика); при отсутствии `READ_CALL_LOG` показывается объяснение («Android не пришлёт номер — скажу "неизвестный номер"»), fallback-объявление «неизвестный номер» в `Announcer.onCall`, оба разрешения отмечены в «Доступ к телефону».
5. **Автоответчик по белому списку молча отказывает без READ_CONTACTS** — исправлено. Включение «Отвечать только сохранённым контактам» запрашивает `READ_CONTACTS` и объясняет в Toast, что без него автоответчик не ответит никому; README RU/EN.
6. **Release notes врали про переиспользование битмапов** — исправлено. `release-notes-1.10.9.md`: фраза «битмапы переиспользуются» удалена.

## Средне

7. **Announcer: поздний onDone сбрасывает busy чужой фразы** — исправлено. `TtsSpeaker`: колбэк `UtteranceDoneListener.onDone(String utteranceId)` (идём от сгенерированных id фраз, включая облачный путь); `Announcer`: busy (`draining`) сбрасывается в `release()` только при совпадении id (`onUtteranceDone`), страховочный таймер-guard и прерывание звонком форсируют освобождение намеренно.
8. **Звонок ждал до 1,2 с в очереди** — исправлено. `Announcer.drain()`: для `item.call` пауза между фразами пропускается — звонок озвучивается немедленно.
9. **Конкатенация русских фрагментов ломает английский порядок слов** — исправлено. Шаблоны с подстановками: `L.s(fmt, args)`/`L.t(c, fmt, args)`; переведены Announcer (уведомления, звонки), Backup, App, AssistantActivity (код микрофона), EdgeTts, ChatActivity, MainActivity (плашка), SettingsActivity (автоответчик, каталог моделей, обновления, промпты, громкость, ключ провайдера). В `assets/i18n_en.json` добавлены 33 ключа-шаблона.
10. **STT-подсказка вела на движок TTS** — исправлено. `MainActivity.renderStt()`: при отсутствии распознавания ведёт на «Speech Services by Google» (`com.google.android.googlequicksearchbox`), market:// с fallback на веб.
11. **Log.d в CloudTts в logcat** — исправлено. `android.util.Log.d("NexusTts", …)` обёрнут в `if (BuildConfig.DEBUG)`.
12. **ModelCatalog: vision по «claude»** — исправлено. Эвристика сужена: claude считается vision только для claude-3/4/opus/sonnet/haiku (без instant); claude-2 и прочие неоднозначные — нет.
13. **Macros.wait блокировал поток до 10 с** — исправлено. Ожидание циклом по ≤100 мс с проверкой флага отмены; `Macros.cancelWait()` вызывается из `AssistantActivity.cancelPendingRequest()` и `onAbort`.
14. **SessionStore.newSession мог удалить текущую сессию** — исправлено. Обрезка до `MAX_SESSIONS` теперь удаляет самую старую по `updatedAt`, но никогда не удаляет сессию, из которой пользователь только что ушёл.
15. **«Забудь» умел удалять фразу, clear стирал всё** — исправлено. `Memory.handle`: `clear` с фразой → forget по фразе; стирание всего — только `clear` с текстом «всё/все/everything/all» (явная команда «очисти всё»); пустой `clear` — уточняющий ответ без стирания. Системный промпт обновлён (`AssistantEngine`).
16. **DeviceTools.location уходил в LLM без явного согласия** — исправлено. Отдельный переключатель «Разрешить геопозицию» (`SettingsStore.geoAllowed`, галочка `geoCb` в настройках, по включению запрашивает разрешение); гейт в `AssistantEngine.runTool` и в самом `DeviceTools.location`; «Доступ к телефону» показывает реальное состояние.
17. **Контакты резались до 30 без предупреждения** — исправлено. `DeviceTools.contacts` добавляет в ответ «показал первые 30 — скажи имя, найду точнее».
18. **Ручной ввод адреса провайдера не сохранялся** — исправлено. `SettingsActivity`: `__custom` открывает диалог ввода, сохранённый адрес идёт в настройки (`applyProvider`), как выбор известного провайдера.
19. **MODIFY_AUDIO_SETTINGS** — используется: `BeepMuter` (глушение системных звуков на время озвучки), `DeviceTools.volume` (громкость по команде), `WakeService`/`AutoAnswer` (режимы аудио, громкая связь). Оставлено в манифесте, описано в README RU/EN.
20. **BUGS_AUDIT.md не был закоммичен** — исправлено: файл перенесён в `docs/BUGS_AUDIT.md` с отметками статуса и закоммичен.

## Не трогали

- Ветку `arena/a891bda5-nexus-speak` — правки только на main.
- Версию (1.10.9 / vc 62) — правки идут поверх релиза, тексты release notes приведены к правде.

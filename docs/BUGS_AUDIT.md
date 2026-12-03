# Аудит Nexus Speak 1.10.9 (vc 62) — статус исправлений

Прогон исправлений от 2.12.2026, ветка main. Всё, что помечено «исправлено», изменено в этом прогоне и проверено сборкой `./gradlew compileDebugJavaWithJavac testDebugUnitTest`.

---

# Ре-аудит после 1.10.10 (vc 63) — статус исправлений 1.10.11

Второй прогон по итогам аудита 1.10.10. Проверено сборкой `:app:compileReleaseJavaWithJavac` и `apksigner verify`.

1. **Cleartext + канал prompt injection через open_url по http** — решено владельцем: базу `network_security_config.xml` не сужать (нужна LAN-серверам 192.168.*), но на уровне кода приложение само не ходит по http наружу. Новая утилита `Net.isPlainHttpAllowed(host)`: резолвит хост через `InetAddress` и разрешает открытый трафик только loopback (127/8, ::1) и приватным IPv4 (10/8, 172.16/12, 192.168/16); на главном потоке DNS-резолв запрещён Android, там имя (не литерал IP) даёт отказ. Применено: `LlmClient.insecureUrl` (чат, vision, каталог, импорт настроек), `WebTools.validate` (http — только локальная сеть, редиректы перепроверяются на каждом хопе; https-путь сохраняет прежний SSRF-запрет локальных/зарезервированных адресов), `EdgeTts`/`CloudTts.checkUrl` (ws/ws http). `ModelCatalog.fetch` перенёс пре-проверку внутрь фонового потока. README RU/EN описывают семантику.
2. **Три строки без перевода** — проверено: ключи уже в `i18n_en.json` с релиза 1.10.10 («Без «Журнала звонков»…», «Без доступа к контактам…», «Edge отклонил запрос (HTTP %s)…»); мёртвый ключ-фрагмент «Edge отклонил запрос (HTTP » удалён. Дополнительно найдены и переведены 5 строк обновлений с полной склейкой (подпись APK, контрольная сумма), ключи-фрагменты заменены целыми.
3. **Конкатенация L.s + …** — исправлено. Все оставшиеся ~49 мест переведены на шаблоны `L.s(fmt, args)` (UpdateChecker, SettingsActivity, ChatActivity, MainActivity, SessionStore, InstallResultReceiver); в `i18n_en.json` добавлены 49 новых ключей-шаблонов, 56 устаревших ключей-фрагментов удалены. Скрипт-проверка: 0 строк без ключа, 0 расхождений %s/%d между RU и EN.
4. **Log.d("NexusTts") в logcat** — проверено: фикс 1.10.10 доехал (`CloudTts`, обёрнуто в `BuildConfig.DEBUG`); дополнительно обёрнут оставшийся `Log.w("NexusTts", …)` в `TtsSpeaker`.
5. **ModelCatalog: vision по имени** — сужено дополнительно: gemini больше не «всё подряд» — только версии 1.5+ и 2.x (gemini-1.0/pro — нет); gpt-4-turbo добавлен, gpt-4o остался; claude-правило 1.10.10 сохранено; общий флаг «vision» в имени по-прежнему работает.
6. **Macros.wait** — проверено: фикс 1.10.10 доехал (цикл ≤100 мс, `cancelWait()` из `cancelPendingRequest`/`onAbort`).
7. **Блокировка Edge в CloudTts** — проверено: `blockEdge()` вызывается только через `TtsProbe.edgeRefusal` (Refused 401/403/404, forbidden/unauthorized); таймаут и обрыв сети не блокируют (в обоих местах вызова: probe и synth).
8. **MODIFY_AUDIO_SETTINGS** — проверено, используется: `BeepMuter` (в т.ч. `AudioManager.setMode`), `DeviceTools.volume`, `AutoAnswer` (громкая связь), `WakeService`. Оставлено в манифесте и в README.
9. **Ручной ввод провайдера __custom** — проверено: `askCustomProvider` сохраняет адрес через `applyProvider` (запись в настройки, сброс чужого ключа, загрузка моделей) — работает.
10. **catch (Throwable ignored)** — сужено: топ-10 опасных мест заменены на `Log.debug` (в DEBUG пишется в crash.log с пометкой [debug]) + осмысленный fallback: `AutoAnswer` (чтение контактов белого списка, acceptRingingCall, громкая связь, завершение звонка), `Backup` (сбор, внутренний файл, публичный файл, восстановление), `TtsSpeaker` (скорость/тон), `WakeService` (полноэкранное уведомление прослушки). Остаток (~120 мест) — фоновые guards закрытия/ресурсов, не влияет на данные.
11. **docs/BUGS_AUDIT.md** — подтверждено: файл в `docs/`, закоммичен (с 1.10.9); раздел статуса обновлён этим блоком.
12. **Ветка arena/a891bda5-nexus-speak** — пересоздана от текущего main (`push origin main:refs/heads/arena/a891bda5-nexus-speak` после удаления старой).

Остаток «catch (Throwable ignored)» считается фоновым и чинится по мере касания кода.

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

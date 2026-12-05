# Liquid Neural Glass

Полноэкранный эффект запускается при ручной проверке на экране расписания. Кнопка, жест и повтор после ошибки используют существующий запрос и общий оверлей. Фоновая проверка по-прежнему обновляет строку состояния расписания.

## Устройство

- `MainActivity.java` управляет запросом, отменой, статусом и передачей фактического результата оверлею.
- `NeuralRefreshOverlay.java` управляет состояниями `IDLE`, `ENTERING`, `CHECKING`, `COLLAPSING`, `RESULT`, `EXITING`, `ERROR` и `CANCELLED`. Анимация слушает реальный результат и может начать завершение до конца входного перехода.
- `NeuralRefreshScene.java` рисует сферу, стекло и сеть на Canvas. Узлы создаются при изменении размеров сцены. Соединения ограничены четырьмя на узел и пересчитываются с заданным интервалом.
- `RefreshBackdrop.java` снимает фон с пониженным разрешением и размывает один раз на отдельном потоке. На Android 12 и новее размытие учитывает системный флаг оконного размытия. При выключенных анимациях проверка и действия остаются доступны со статической сценой.
- `LiquidMotion.java` содержит параметры эффекта. `NeuralRefreshPreviewActivity.java` в debug-сборке использует тот же оверлей с управляемыми результатами и задержками.

## Настройка

| Параметры в `LiquidMotion.java` | Значения |
|---|---|
| `OVERLAY_ENTER_MS`, `OVERLAY_EXIT_MS` | 350 мс |
| `NETWORK_SPAWN_MS`, `NETWORK_COLLAPSE_MS` | 400 мс |
| `ORB_PULSE_MS`, `ORB_MIN_SCALE`, `ORB_MAX_SCALE` | 2200 мс, 0,94–1,06 |
| `ORB_SIZE_DP`, `GLOW_INTENSITY` | 72 dp, интенсивность 0,60 |
| `PARTICLE_COUNT`, `MIN_PARTICLES`, `MAX_PARTICLES` | 34 узла, диапазон 25–40 |
| `MIN_PARTICLE_DP`, `MAX_PARTICLE_DP`, `PARTICLE_OPACITY`, `PARTICLE_SPEED` | 1,5–3 dp, прозрачность 0,63, скорость 1,0 |
| `CONNECTION_RADIUS_DP`, `MAX_CONNECTIONS_PER_NODE` | 90 dp, четыре соединения |
| `LINE_WIDTH_DP`, `DARK_LINE_OPACITY`, `LIGHT_LINE_OPACITY` | 0,68 dp, прозрачность 0,62 и 0,79 |
| `BLUR_INTENSITY_DP`, `GLASS_OPACITY` | 20 dp, прозрачность 0,49 |
| `LIGHT_THEME_COLORS`, `DARK_THEME_COLORS` | Палитра и сила стекла, света и свечения для каждой темы |

## Предпросмотр

Установи debug-сборку и запусти нужный сценарий через ADB.

```powershell
adb shell am start -n ru.chehtk.schedule/.NeuralRefreshPreviewActivity --es result updated --el delay_ms 2600
adb shell am start -n ru.chehtk.schedule/.NeuralRefreshPreviewActivity --es result current --el delay_ms 0
adb shell am start -n ru.chehtk.schedule/.NeuralRefreshPreviewActivity --es result error --ez light true
adb shell am start -n ru.chehtk.schedule/.NeuralRefreshPreviewActivity --es result checking --ez motion false
```

Для повторного запуска сценария с другими параметрами перед командой выполни `adb shell am force-stop ru.chehtk.schedule`. Сценарий `checking` длится до отмены. В сценарии `error` кнопка «Повторить» запускает успешный ответ. Все сценарии предпросмотра локальные.

## Проверки

- На Android 14 проверены ручное обновление кнопкой и свайпом, отсутствие оверлея при фоновой проверке, повтор после отключения сети, быстрые повторные касания и отмена кнопкой «Назад».
- Реальный запрос завершился с результатом «Расписание актуально». Debug-предпросмотр проверил стягивание частиц и сообщение «Расписание обновлено», мгновенный ответ, светлую тему с предупреждением и статическую сцену с выключенными анимациями.
- `dumpsys gfxinfo` за 2 секунды фазы проверки на эмуляторе зафиксировал 126 кадров, из них 3 помечены Android как janky (2,38%). Медиана 28 мс, 95-й процентиль 42 мс. Производительность на физических устройствах отдельно не измерялась.
- Офлайн-сборка debug и release прошла. Все 26 модульных тестов прошли. Lint сообщил 0 ошибок и 21 предупреждение.
- Подписанный APK сохранил сертификат и версию 1.3.0. Снимки проверки, стягивания и результата находятся в `build/reports/neural-refresh`.

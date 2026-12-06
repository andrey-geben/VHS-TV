# VHS-TV

Android TV-приложение для мозаики камер VHS-Streamer.

## Возможности (0.1.12)

- **автопоиск сервера** в локальной сети и подключение по коду приставки;
- **сопряжение по коду** (выдаёт администратор в `/tv`), токен сохраняется
  на телевизоре;
- **профиль с сервера**: только разрешённые приставке камеры, дубли потоков,
  HLS/WebRTC-адреса, события;
- **мозаика** HLS-потоков с выбором камер и звуком только на выбранной;
- **полный экран** по OK, подсветка камеры при событии;
- **плеер ExoPlayer**: переход на край эфира при старте, целевое отставание
  1,5 с, «сторож потока» — при зависании 6 секунд плеер сам перезапускает поток;
- **обновление с сервера**: проверка версии **до входа в мозаику**, скачивание APK,
  проверка SHA-256, установка;
- **отчёт о падении** на сервер (`POST /api/tv/crash`);
- подпись `VHS-TV v… © 2026 Andrew Geben` на экране сопряжения;
- отзыв доступа на сервере (отозванные приставки удаляются автоматически).

## Обновление и версии

- Сервер отдаёт APK по `/tv/download` и метаданные по `/api/tv/app/version`
  (версия, SHA-256, размер).
- Приложение при запуске сравнивает свою версию с серверной и показывает
  кнопку «Обновить до …» ещё на экране сопряжения.
- Текущая версия: **0.1.12** (versionCode 13).

## Сборка и интеграция с сервером

### 1. Версия

Перед сборкой поднимите версию в `app/build.gradle.kts`:

```kotlin
versionCode = 13          // всегда +1
versionName = "0.1.12"    // человекочитаемая
```

`versionName` попадает в подпись на экране сопряжения и в сравнение с сервером,
`versionCode` — в установку обновления поверх старой версии.

### 2. Ключ подписи

Релиз подписывается постоянным ключом — без него Android не установит обновление
поверх предыдущей версии.

```powershell
keytool -genkeypair -v -keystore keystore/vhs-tv-release.jks -alias vhs-tv `
  -keyalg RSA -keysize 2048 -validity 10000 `
  -storepass <пароль> -keypass <пароль> `
  -dname "CN=VHS-TV, OU=VHS, O=Andrew Geben, L=Nizhny Tagil, C=RU"
```

Реквизиты хранятся в `keystore.properties` (в git **не** попадает):

```properties
storeFile=keystore/vhs-tv-release.jks
storePassword=<пароль>
keyAlias=vhs-tv
keyPassword=<пароль>
```

**Ключ и пароль нужно сохранить**: потеря ключа = невозможность обновлять
приложение (только удаление и установка заново).

### 3. Сборка релиза

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot'
.\gradlew.bat --no-daemon :app:assembleRelease
```

Результат: `app/build/outputs/apk/release/app-release.apk` (подписан).
Проверка подписи:

```powershell
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

Debug-сборка (`assembleDebug`) годится только для быстрых тестов:
после перехода на release-ключ приложение придётся один раз удалить с телевизора.

### 4. Публикация на сервере Streamer

1. Скопировать APK в корень Streamer как `VHS-TV.apk`.
2. В `tv_api.py` поднять версию:

```python
version = "0.1.12"
```

3. Перезапустить Streamer.
4. Проверить:

```http
GET /api/tv/app/version
→ {"available": true, "version": "0.1.12", "size": 13501653, "sha256": "…", "url": "/tv/download"}
GET /tv/download        → 200, application/vnd.android.package-archive
```

Приложение при запуске само сравнивает свою версию с серверной и показывает
кнопку «Обновить до …» **до входа в мозаику** — даже если плеер сломан.

### 5. Совместимость с сервером

Приложение использует эндпоинты Streamer:

| Эндпоинт | Назначение |
|---|---|
| `GET /api/tv/app/version` | проверка обновления, SHA-256 |
| `GET /tv/download` | скачивание APK |
| `POST /api/tv/pair` | сопряжение по коду |
| `GET /api/tv/profile` | камеры, дубли потоков, HLS/WebRTC |
| `GET /api/tv/events` | события для подсветки плиток |
| `POST /api/tv/crash` | отчёт о падении |

Минимальная версия сервера — с поддержкой `/api/tv/app/version` и
`/api/tv/crash` (появились вместе с 0.1.8).

### 6. Релиз на GitHub

```powershell
git tag v0.1.12
git push origin v0.1.12
gh release create v0.1.12 app/build/outputs/apk/release/app-release.apk#VHS-TV-0.1.12-release.apk `
  --title "VHS-TV 0.1.12" `
  --notes "Край эфира, сторож потока, проверка обновления до мозаики"
```

APK прикладывается к релизу как бинарный ассет; в git он не коммитится.

## Требования

- Android TV / приставка, Android 8+;
- сервер VHS-Streamer с включённым разделом Android TV;
- дублированные потоки камер;
- APK устанавливается вручную.

## Сборка

Нужны:

- JDK 17;
- Android SDK (compileSdk 35);
- Gradle 8.9.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot'
.\gradlew.bat :app:assembleDebug
```

Если Gradle wrapper ещё не создан, можно использовать установленный Gradle:

```powershell
gradle :app:assembleDebug
```

APK:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Для сборки на Windows с путём, содержащим кириллицу, в `gradle.properties` включён:

```text
android.overridePathCheck=true
```

## Настройка сервера

В VHS-Streamer:

1. Укажите камерам группу и признак «общая».
2. Проверьте, что камеры подключены к Streamer.
3. Откройте раздел Android TV.
4. Создайте код ТВ-приставки.
5. Передайте пользователю адрес сервера и код.

Подробная инструкция: `VHS-Streamer/docs/android-tv.md`.
На сервере: `/tv/help`.

## Первый запуск

1. Введите адрес сервера.
2. Введите код ТВ-приставки.
3. Выберите камеры.
4. Нажмите «Сохранить и открыть мозаику».

## Ограничения MVP

- нет автоматического теста MediaCodec;
- рекомендация по числу потоков пока приблизительная;
- HLS работает по HTTP в локальной сети;
- публичный HTTPS и проверка железа будут следующими этапами.

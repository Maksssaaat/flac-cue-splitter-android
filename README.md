# FLAC CUE Splitter (Android)

Офлайн Android-приложение для разрезки FLAC-образов по `.cue` (или встроенному `CUESHEET`) на отдельные треки **без потери качества**.

## Возможности
- **Lossless-нарезка через `libFLAC 1.5.0` (NDK/JNI)** без FFmpegKit, с сохранением исходной частоты дискретизации, разрядности (включая 16/44.1, 24/96, 24/192) и числа каналов.
- **Потоковая обработка за один проход декодирования** с минимальным потреблением памяти и поддержкой уровней сжатия `0–8` (по умолчанию `5`).
- **Полноценный парсер CUE (`:core-cue`)**:
  - Кодировки: `UTF-8` (с/без BOM), `UTF-16 LE/BE` (с/без BOM), `Windows-1251`, `Shift-JIS` — автоопределение и ручной выбор на экране предпросмотра.
  - Директивы: `TITLE`, `PERFORMER`, `SONGWRITER`, `FILE` (включая несколько файлов), `TRACK`, `INDEX 00/01/..`, `PREGAP`, `POSTGAP`, `ISRC`, `CATALOG`, `FLAGS`, `REM`.
  - Автоподстановка `.wav` → `.flac`, если в папке есть одноимённый `.flac`.
  - Поддержка встроенного блока `CUESHEET` (с сохранением точных смещений сэмплов).
  - Точная формула перевода кадров в сэмплы: `sample = totalFrames * sampleRate / 75` в `Long`.
  - `INDEX 00` добавляется к предыдущему треку (настраивается), `HTOA` сохраняется как трек `00` (настраивается).
- **Метаданные и обложка**:
  - Стандартные Vorbis Comments (`TITLE`, `ARTIST`, `ALBUM`, `ALBUMARTIST`, `TRACKNUMBER`, `TRACKTOTAL`, `DISCNUMBER`, `DISCTOTAL`, `DATE`, `GENRE`, `COMPOSER`, `SONGWRITER`, `ISRC`, `CATALOG`, `DISCID`, `COMMENT`, `ENCODED-BY`, а также `REPLAYGAIN_*` и дополнительные `REM`).
  - Встраивание обложки (`METADATA_BLOCK_PICTURE`) из исходного FLAC либо из `cover.jpg` / `folder.jpg` (`.jpeg`, `.png`).
- **Storage Access Framework (SAF)** без `MANAGE_EXTERNAL_STORAGE`, работа в фоне через `SplitForegroundService` (`dataSync`) с прогрессом и отменой.
- **Надёжность**: исходные файлы никогда не изменяются; запись во временный `.tmp` с переименованием после успеха и удалением при ошибке/отмене; проверка свободного места; обработка конфликтов имён (`суффикс (1)` / `пропустить` / `перезаписать`), недопустимых символов, зарезервированных имён, битых FLAC и неверных `INDEX`.
- **UI**: Jetpack Compose + Material 3, светлая и тёмная темы (dynamic colors на Android 12+), русский и английский языки, выбор треков, шаблон имени (`{track:02} - {title}.flac`), редактирование тегов альбома и треков.
- **Пакетная обработка**: рекурсивное сканирование папки, очередь альбомов с выбором и редактированием тегов, последовательное выполнение с изоляцией ошибок.
- **Поддержка страниц памяти 16 КБ**: NDK `28.2.13676358`, флаги линковщика `-Wl,-z,max-page-size=16384` и `-Wl,-z,common-page-size=16384`, `jniLibs.useLegacyPackaging = false`.

## Архитектура модулей
- `:core-cue` — чистый Kotlin/JVM модуль: определение кодировки, парсер CUE, резолвер `.wav`→`.flac`, конвертер встроенного `CUESHEET`, планировщик нарезки, форматтер имён, построитель метаданных и парсер заголовков обложек.
- `:core-flac` — Android Library с нативным движком `libFLAC 1.5.0` (JNI + CMake) и host-сборкой для прогона реальных JNI-тестов через `./gradlew test`.
- `:app` — Jetpack Compose, Material 3, MVVM (`MainViewModel`), DataStore, SAF-репозиторий и `SplitForegroundService`.

## Сборка и тесты
Требуются: JDK 17+, Android SDK API 35, NDK `28.2.13676358`, CMake `3.31.6`.

```bash
./gradlew lint test assembleDebug
```

Готовый debug APK: `app/build/outputs/apk/debug/app-debug.apk`.
В GitHub Actions (`.github/workflows/ci.yml`) на каждый push в `main` / `feature/**` запускаются `lint`, `test`, `assembleDebug`, проверка выравнивания всех `.so` на 16 КБ (`LOAD align >= 0x4000`) и выгрузка APK как артефакта `flac-cue-splitter-debug-apk`.

## Ключевые тесты
- `:core-cue:test` — определение кодировок (UTF-8/UTF-16/Windows-1251/Shift-JIS), директивы CUE, `.wav`→`.flac`, `INDEX 00`, `HTOA`, встроенный `CUESHEET` (включая 192 кГц), неверные индексы, шаблоны/санитизация/конфликты, метаданные и обложки.
- `:core-flac:testDebugUnitTest` — реальные JNI-тесты на `libFLAC 1.5.0` со сгенерированными FLAC **16/44.1**, **24/96** и **24/192**: побитовое сравнение склеенного PCM всех треков с оригиналом, сжатие `0` и `8`, round-trip Vorbis Comments и PNG-обложки, встроенный `CUESHEET`, битые/усечённые FLAC, отмена и атомарная очистка `.tmp`.
- `:app:testDebugUnitTest` — агрегация состояния пакетной обработки.

## Документация и лицензии
- [docs/PLAN.md](docs/PLAN.md) — план-чеклист этапов разработки.
- [docs/DECISIONS.md](docs/DECISIONS.md) — зафиксированные архитектурные решения.
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) — версии, SHA-256 и лицензии сторонних библиотек (`libFLAC 1.5.0` — BSD-3-Clause, см. `core-flac/src/main/cpp/third_party/flac/COPYING.Xiph`).
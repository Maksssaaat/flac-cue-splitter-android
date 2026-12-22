# Сторонние библиотеки и лицензии (Third-Party Notices)

Этот проект использует следующие библиотеки с открытым исходным кодом.

## libFLAC (xiph/flac) — версия 1.5.0
- **Источник**: https://github.com/xiph/flac/releases/tag/1.5.0
- **Архив**: `flac-1.5.0.tar.xz`
- **SHA-256**: `f2c1c76592a82ffff8413ba3c4a1299b6c7ab06c734dee03fd88630485c2b920`
- **Лицензия**: BSD-3-Clause (Xiph.Org Foundation; полный текст см. в `core-flac/src/main/cpp/third_party/flac/COPYING.Xiph`).
- **Примечание**: используются исключительно исходники библиотеки `libFLAC` (без `libFLAC++`, CLI-утилит и GPL-компонентов).

## AndroidX / Jetpack Compose / Material 3
- **Лицензия**: Apache License 2.0
- **Библиотеки**:
  - `androidx.core:core-ktx`
  - `androidx.lifecycle:*`
  - `androidx.activity:activity-compose`
  - `androidx.compose.*` (BOM, UI, Material 3, Material Icons Extended)
  - `androidx.documentfile:documentfile`
  - `androidx.datastore:datastore-preferences`

## Kotlin & Kotlinx Coroutines
- **Лицензия**: Apache License 2.0
- **Библиотеки**:
  - `org.jetbrains.kotlin:*`
  - `org.jetbrains.kotlinx:kotlinx-coroutines-*`

## Тестовые зависимости
- **JUnit 4** (`junit:junit`): Eclipse Public License 1.0 (EPL-1.0)
- **AndroidX Test / Espresso**: Apache License 2.0

---

Лицензия Apache 2.0: https://www.apache.org/licenses/LICENSE-2.0
Лицензия BSD-3-Clause (Xiph.Org): https://opensource.org/license/bsd-3-clause
Лицензия EPL-1.0: https://www.eclipse.org/legal/epl-v10.html

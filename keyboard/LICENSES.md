# Лицензии и сторонние компоненты

## Важно о лицензии репозитория
Корневой файл `LICENSE` репозитория `ehroz1/outbox` содержит **GPL-3.0**.
Коммерческое распространение разрешено, но при распространении скомпилированного приложения необходимо раскрывать исходный код (и предоставлять пользователям права по GPL-3.0). Если требуется закрытый проприетарный код, владелец репозитория может изменить лицензию на собственные файлы (совместимость с Apache-2.0 сохраняется).

## Библиотеки в APK (этап 1)
- **Kotlin Standard Library** (`2.2.21`) — Apache-2.0.
- **AndroidX Core KTX** (`1.17.0`) — Apache-2.0.
- **AndroidX Lifecycle Runtime KTX** (`2.9.4`) — Apache-2.0.
- **AndroidX Activity Compose** (`1.11.0`) — Apache-2.0.
- **Jetpack Compose BOM** (`2025.12.00`: `ui`, `foundation`, `material3`, `ui-tooling-preview`) — Apache-2.0.
- **AndroidX ProfileInstaller** (`1.4.1`) — Apache-2.0.

## Словари (производные бинарные файлы `.dict` в `app/src/main/assets/dict/`)
- **Русский (`ru.dict`) и английский (`en.dict`)**:
  - Источник: [hermitdave/FrequencyWords](https://github.com/hermitdave/FrequencyWords) (данные OpenSubtitles 2018, файлы `content/2018/ru/ru_50k.txt` и `content/2018/en/en_50k.txt`).
  - SHA коммита: `525f9b560de45753a5ea01069454e72e9aa541c6`.
  - Лицензия: код — MIT, **данные — CC BY-SA 4.0**.
  - Производные файлы `ru.dict` и `en.dict` распространяются под **CC BY-SA 4.0**.
- **Таджикский (`tg.dict`)**:
  - Источник: [Tajik Wikipedia](https://dumps.wikimedia.org/tgwiki/latest/tgwiki-latest-pages-articles.xml.bz2) (`tgwiki-latest-pages-articles.xml.bz2`).
  - Дата дампа (`Last-Modified`): `Tue, 01 Dec 2026 23:42:53 GMT`.
  - Лицензия: **CC BY-SA 4.0**.
  - Производный файл `tg.dict` распространяется под **CC BY-SA 4.0**.

## Библиотеки только для тестов и бенчмарков (в release APK не попадают)
- **JUnit 4** (`4.13.2`) — EPL-1.0.
- **Robolectric** (`4.16.1`) — MIT.
- **AndroidX Test Ext JUnit** (`1.3.0`), **Test Runner** (`1.7.0`), **UI Automator** (`2.3.0`), **Benchmark Macro JUnit4** (`1.4.1`) — Apache-2.0.

## Компоненты, НЕ используемые на этапе 1
- **FlorisBoard** — на этапе 1 код не заимствован.
- **TinyASR** (запланирован на этап 2): https://github.com/dkaraush/tinyasr
  - Лицензия: **Apache-2.0**, начиная с коммита `ded454fb88` (2026-12-29; ранние коммиты были под GPL-3.0).
  - Последний проверенный коммит: `c2e03f2644` (2026-12-29). Перед подключением на этапе 2 перепроверить `LICENSE` выбранного коммита и моделей.

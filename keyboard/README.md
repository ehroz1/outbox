# Клавиатура «Тез» (рабочее название) — Этап 1

Системный метод ввода (IME) для Android (`minSdk 26`, `targetSdk 36`). Весь интерфейс клавиатуры рисуется одним `View` на `Canvas`. Настройки и мастер первой настройки — на Jetpack Compose (Material 3).

Подробная архитектура и карта разрешений по этапам: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).
Лицензии и источники словарей: [LICENSES.md](LICENSES.md) и [tools/dict/SOURCES.md](tools/dict/SOURCES.md).

## Переименование приложения
Откройте `keyboard/gradle.properties` и измените `APP_NAME=Тез` (при необходимости также `APP_ID=com.ehroz.keyboard`).

## Зеркало Maven Central
В `settings.gradle.kts` и `gradle.properties` временно указан официальный прокси `https://cache-redirector.jetbrains.com/maven-central` (в облачной среде Maven Central отвечает HTTP 429). На своей машине можно вернуть `mavenCentral()` и убрать `MAVEN_MIRROR_URL`.

## Сборка и тесты
```bash
cd keyboard
./gradlew :core:test :app:testDebugUnitTest
./gradlew :app:lintRelease
./gradlew :app:assembleRelease :benchmark:assembleBenchmarkRelease
```
Если в корне `keyboard/` нет файла `keystore.properties`, release-сборка подписывается тестовым debug-ключом.

Для публикации задайте `keystore.properties`:
```properties
storeFile=path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

## Пересборка словарей
```bash
python3 tools/dict/build_dicts.py
```
Сырые файлы скачиваются в `tools/dict/raw/` (в git не попадают), готовые `.dict` кладутся в `app/src/main/assets/dict/`.

## Установка и замеры на телефоне
```bash
./scripts/measure_device.sh app/build/outputs/apk/release/app-release.apk
```
Внутри приложения цифры доступны в разделе **Настройки → Приватность и данные → Диагностика скорости**.

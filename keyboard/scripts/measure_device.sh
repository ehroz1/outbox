#!/usr/bin/env bash
# Скрипт замеров на реальном Android-устройстве (adb).
# Использование: ./scripts/measure_device.sh [путь_к_apk]
set -euo pipefail

APK="${1:-app/build/outputs/apk/release/app-release.apk}"
PKG="com.ehroz.keyboard"
IME="$PKG/.ime.KbdService"

if ! command -v adb >/dev/null 2>&1; then
  echo "Ошибка: adb не найден в PATH."
  exit 1
fi

echo "1) Установка $APK ..."
adb install -r "$APK"

echo "2) Включение и выбор клавиатуры ..."
adb shell ime enable "$IME"
adb shell ime set "$IME"

echo "3) Открытие экрана настроек / мастера ..."
adb shell am start -n "$PKG/.settings.OnboardingActivity" || adb shell am start -n "$PKG/.settings.SettingsActivity"

echo ""
echo "Теперь откройте поле ввода на телефоне, нажмите на него, введите 10–15 слов и нажмите Enter в этом терминале."
read -r -p "Готово? [Enter] " _

echo ""
echo "=== Память (dumpsys meminfo $PKG) ==="
adb shell dumpsys meminfo "$PKG" | grep -E "TOTAL PSS|TOTAL RSS|TOTAL:|Native Heap|Dalvik Heap|Graphics" || true

echo ""
echo "=== Кадры (dumpsys gfxinfo $PKG framestats) ==="
adb shell dumpsys gfxinfo "$PKG" framestats | head -n 45 || true

echo ""
echo "=== Где смотреть цифры внутри приложения ==="
echo "Настройки → Приватность и данные → Диагностика скорости → Скопировать отчёт"
echo ""
echo "=== Опционально: запись Perfetto trace с секциями kbd:* ==="
echo "adb shell perfetto --txt -c - -o /data/misc/perfetto-traces/kbd.perfetto-trace <<'EOF'"
echo "buffers { size_kb: 32768 }"
echo "data_sources { config { name: \"linux.ftrace\" ftrace_config { atrace_apps: \"$PKG\" atrace_categories: \"view\" atrace_categories: \"input\" } } }"
echo "duration_ms: 10000"
echo "EOF"
echo "adb pull /data/misc/perfetto-traces/kbd.perfetto-trace ."

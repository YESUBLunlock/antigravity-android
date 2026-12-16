<div align="center">

  <p>
    <a href="README.md">English</a> &nbsp;&bull;&nbsp; <a href="README.zh-CN.md">简体中文</a> &nbsp;&bull;&nbsp; <b>Русский</b>
  </p>

  <br/>

  <img src="docs/assets/logo.png" alt="Antigravity" width="88" height="88" style="border-radius: 20px;" />

  # Antigravity для Android

**Автономная среда разработки на базе ИИ, работающая нативно на Android и ARM64.**

  [![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://android.com)
  [![Arch](https://img.shields.io/badge/ARM64-v8.0--A%2B-blue?style=flat-square)](https://arm.com)
  [![Release](https://img.shields.io/badge/Версия-2.5.0-blueviolet?style=flat-square)](https://github.com/YESUBLunlock/antigravity-android/releases)
  [![Core](https://img.shields.io/badge/Core-2.41.1-0ea5e9?style=flat-square)](https://antigravity.google)
  [![License](https://img.shields.io/badge/Лицензия-Apache_2.0-orange?style=flat-square)](LICENSE)

  <br/>

  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/hero_dark.png">
    <source media="(prefers-color-scheme: light)" srcset="docs/assets/hero_light.png">
    <img alt="Интерфейс Antigravity" src="docs/assets/hero_dark.png" width="100%" style="border-radius: 12px; border: 1px solid rgba(128,128,128,0.2);" />
  </picture>

</div>

---

### Обзор

**Antigravity для Android** переносит автономное агентное программирование прямо на мобильное устройство.

Никаких PRoot, chroot или накладных расходов виртуализации. Antigravity исполняется **нативно в пространстве пользователя Android (Bionic)**, раскрывая полную скорость физических ядер CPU и накопителей UFS. Агент на базе моделей Gemini автономно анализирует кодовую базу, редактирует файлы проекта, компилирует бинарники и запускает тесты полностью локально.

---

### Что нового в v2.5

* **Паритет с Core 2.41.1:** Портировано официальное ядро Antigravity ARM64 (`2.41.1-6030960702128128`) с аутентифицированным запуском UI (`POST /auth/mint`), нативной раздачей Hub UI из ядра, инъекцией Android-шимов и сборками (стандартная и с обходом ограничений).
* **Исправления стабильности Android:** Отключена неподдерживаемая Linux-песочница в `RunCommandHandler.isSandboxEnabled` (Issues #40/#41), исправлен мост PTY-оболочки для Android 17 (PR #36), исправлено разрешение путей SAF в `Downloads` (Issue #41) и добавлено восстановление потоков ConnectRPC после фона.
* **Модульная архитектура:** Разделение ядра на 6 изолированных подсистем (`modules/*`) с отдельными тестами.
* **Нативный сплэш:** Отрисовка анимации точек на Canvas экономит ~40 МБ RAM и ускоряет запуск.
* **Desktop Mode:** Мгновенный переключатель в настройках *Appearance* для планшетов, клавиатур и Samsung DeX.
* **Поддержка ARMv8.0-A:** Встроенная эмуляция атомиков и SIMD (`liblse_compat.so`) для старых чипсетов.
* **Фоновый микро-демон:** Легковесный `agy-daemon` (<10 МБ RAM) с планировщиком cron, слежением за файлами и очередью AI-задач.

---

### Ключевые возможности

* **Автономный агент:** Планирует задачи, правит код по всему проекту, вызывает консольные инструменты и устраняет ошибки сборки.
* **Привилегии Shizuku:** Прямой доступ к ADB-оболочке (`uid=2000`) без root для установки пакетов и чтения системных логов.
* **Встроенный менеджер `pkg`:** Быстрая установка инструментариев (`git`, `python`, `node`, `clang`) из репозиториев Termux.
* **Адаптивный интерфейс:** Удобное сенсорное управление на телефоне с возможностью переключения в десктопный вид.
* **Бесшовные обновления:** Единый ключ подписи гарантирует сохранение сессий и проектов при обновлении APK.

---

### Быстрый старт

1. **Скачайте APK** со страницы [Releases](https://github.com/YESUBLunlock/antigravity-android/releases):
   * `antigravity.apk` — стандартная версия (оригинальные проверки Google).
   * `antigravity-region-bypass.apk` — версия с обходом проверки учетных записей.
2. **Предоставьте доступ к памяти** (`Все файлы`). *(Опционально: подключите Shizuku для доступа к ADB)*.
3. **Установите рабочее окружение** в терминале или через агента:
   ```bash
   pkg update && pkg install git python nodejs
   ```

---

### Сборка и тестирование

```bash
# Сборка стандартного релизного APK (dist/antigravity.apk):
bash build.sh

# Сборка релизного APK с обходом проверок (dist/antigravity-region-bypass.apk):
bash build.sh --region-bypass

# Запуск полного набора тестов:
bash test_all_modules.sh
```

---

### Структура проекта

```text
antigravity/
├── config/             # Константы приложения, пути окружения и правила агента
├── modules/            # Модульная архитектура ядра (v2.4+)
│   ├── core/           # Распаковка, glibc-линковщик, системные шимы, SHA-256
│   ├── patches/        # Движок бинарного патчинга (системные вызовы, DNS, SIGILL)
│   ├── io/             # Шина ввода-вывода (I/O Bus): event broker, FIFO, сокеты
│   ├── env/            # Резолвер путей, диагностика, логи Flight Recorder, CLI
│   ├── builder/        # Сборщик APK без Gradle (javac, D8, aapt, zipalign, apksigner)
│   └── runner/         # Подготовка рантайма, health probe, E2E тесты
├── app/                # Android-хост (нативный сплэш, WebView, мосты)
├── web/                # Лёгкие Android WebView-шимы (Hub UI раздаётся ядром 2.41.1)
├── env/                # Bionic userspace, оверлей Termux, менеджер pkg, liblse_compat
├── docs/assets/        # Скриншоты, баннеры и диаграммы
├── build.sh            # Корневой скрипт сборки APK
└── test_all_modules.sh # Полный набор тестов для всех 6 модулей
```

> [!TIP]
> Каждый модуль в `modules/`, `app/`, `web/` и `env/` содержит собственный файл `README.md` с глубоким описанием архитектуры и компонентов.

---

### Источник и благодарности

* **Исходный проект Android-порта:** Данный репозиторий основан на [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android), сохраняет оригинальную лицензию Apache 2.0 и архитектуру, дополняя их обновлённым ядром и исправлениями для Android.
* **Апстрим-ядро:** Бинарный файл `language_server` взят из официального дистрибутива [Google Antigravity](https://antigravity.google) для Linux ARM64 (`2.41.1`).

---

### Отказ от ответственности

> [!IMPORTANT]
> * **Неофициальный проект:** Это независимый открытый порт сообщества, не связанный с компанией Google LLC и не одобренный ею.
> * **Использование на свой страх и риск:** Программное обеспечение предоставляется «КАК ЕСТЬ» (AS IS) без каких-либо гарантий. Разработчики и контрибьюторы не несут ответственности за ограничения учётных записей, потерю данных или сбои устройств, включая использование модифицированных сборок (`antigravity-region-bypass.apk`).
> * **Соблюдение правил:** Проект предназначен для образовательных и исследовательских целей. Пользователи самостоятельно несут ответственность за соблюдение Условий использования Google Antigravity и применимого законодательства.

---

<div align="center">
  <sub>Распространяется под лицензией <a href="LICENSE">Apache 2.0</a></sub>
</div>

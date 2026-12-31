<div align="center">

  <p>
    <a href="README.md">English</a> &nbsp;&bull;&nbsp; <a href="README.zh-CN.md">简体中文</a> &nbsp;&bull;&nbsp; <b>Русский</b>
  </p>

  <br/>

  <img src="docs/assets/logo.png" alt="Antigravity" width="88" height="88" style="border-radius: 20px;" />

  # Antigravity for Android

  **Локальная среда разработки с ИИ на Android (ARM64).**

  Android 7+ · ARM64 · Core 2.41.1 · [Стандартная сборка 2.41.2-fix8](https://github.com/YESUBLunlock/antigravity-android/actions/workflows/standard-apk.yml) · [Релизы](https://github.com/YESUBLunlock/antigravity-android/releases)

</div>

---

### Описание

**Antigravity for Android** упаковывает официальный Google Antigravity (Linux ARM64 `2.41.1`) в автономный APK для Android. Среда работает напрямую в пользовательском пространстве Android (Bionic + встроенный загрузчик glibc) без PRoot, chroot и виртуализации.

Репозиторий объединяет наработки [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android) и [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android), сохраняя единый ключ подписи для обновления поверх старой версии, переключатель режима рабочего стола и рабочую сборку обеих редакций (`antigravity.apk` и `antigravity-region-bypass.apk`) для ядра `2.41.1`.

### Интерфейс

Это макеты интерфейса, а не снимки экрана устройства. Набор моделей зависит от аккаунта и поставщика API.

<p align="center">
  <a href="docs/assets/screenshots/tablet-home.png"><img src="docs/assets/screenshots/tablet-home.png" width="96%" alt="Планшет · Альбомный режим" /></a>
  <br/><strong>Планшет · Альбомный режим</strong>
</p>

На планшете список диалогов виден рядом с чатом. На телефоне откройте боковую панель через меню в левом верхнем углу.

<p align="center">
  <a href="docs/assets/screenshots/phone-home.png"><img src="docs/assets/screenshots/phone-home.png" width="39%" alt="Телефон · Портретный режим" /></a>
  &nbsp;&nbsp;
  <a href="docs/assets/screenshots/model-picker.png"><img src="docs/assets/screenshots/model-picker.png" width="39%" alt="Выбор модели" /></a>
  <br/><strong>Телефон · Портретный режим &nbsp; · &nbsp; Выбор модели</strong>
</p>

В разделе **Настройки → Внешний вид → Interface style** доступны **Original**, **Upstream** (увеличенные зоны нажатия) и **This repo** (графитовые и бирюзовые тона). Светлая и тёмная темы настраиваются отдельно.

Настройте **Custom API** в разделе **Настройки → Модели**. В меню чата эти модели появятся отдельной группой. В подменю **Orchestrator** выберите модель для планирования. Если не указать исполнителя, обе роли получит одна модель.

---

### Включённые возможности

* **Ядро `2.41.1` и совместимость с Android (`go1.28-20261207-RC00`):**
  * Патчи seccomp для Android 7–16 (`faccessat2`, `fchmodat2`, `pidfd_open`, `copy_file_range`).
  * Отключение десктопной песочницы терминала: проверка `CONFIG_USER_NS=n` (`exebox.userNamespacesBlocked`) и патч `RunCommandHandler.isSandboxEnabled` (исключает ошибку `libloader.so: invalid argument`).
  * Поддержка ARMv8.0-A: сохранение обработчика `SIGILL` (`rt_sigaction`/`setsig`/`rtsigprocmask`) + `liblse_compat.so` (`SA_ONSTACK`, эмуляция LSE/RDM/FCMA).
  * Опциональная сборка `--region-bypass`: обновлённые патчи CLI, `PersonalAuthValidator.Validate` и голосовых флагов для `2.41.1`.
* **Среда Rust `agy-box`:**
  * Единый бинарник для многопоточного `pkg` (`git`, `python`, `nodejs`, `clang`, `openjdk-21`), фонового планировщика `agy-daemon` без Python, `agy-fix-paths`, `agy-notify` и прямых симлинков инструментов.
  * Встроенные `libagy-go-dns.so` и хранилище сертификатов Java TLS `cacerts`.
* **Интерфейс и инструменты:**
  * Многоязычный интерфейс: 16 официальных локалей `i18n` + 6 языковых пакетов Android UI (включая русский, английский, китайский, испанский и арабский с RTL).
  * Голосовой режим реального времени (WebRTC/WebAudio) и нативные `webp_encoder` / `webm_encoder`.
  * Поддержка Gemini API Key (BYOK) с перезапуском ядра в приложении, переключатель Desktop Mode, резервное копирование и восстановление, восстановление потоков ConnectRPC/WebSocket после фона (`ws-resume`).
  * Smart Android Marketplace, OAuth плагинов, PDF.js и встроенный **Craft Anything (302 MCP-инструмента) + нативный ARM64 Ghidra 12.1.4** (`decompile`/`sleigh` + `craft-ghidra-setup`).
* **Системная интеграция:**
  * Универсальная поддержка Sui (Magisk/KernelSU/APatch), официального Shizuku и форков Shizuku (`rish_agy.dex` + `ShizukuProvider`).
  * SAF `DocumentsProvider` для доступа внешних редакторов к файлам проектов без Root.
  * Локальный мост USB-C OTG (`127.0.0.1:45159`) для ADB, Fastboot и USB-Serial UART без Root.
  * Управление питанием и пробуждением, кнопка остановки в уведомлении и встроенное OTA-обновление из GitHub Releases с учётом установленной редакции.

---

### Быстрый старт

1. **Скачайте APK** в разделе [Releases](https://github.com/YESUBLunlock/antigravity-android/releases):
   * `antigravity.apk` — стандартная сборка (оригинальные проверки аккаунта и региона).
   * `antigravity-region-bypass.apk` — сборка с патчами проверки аккаунта и голосовых ограничений.
2. **Выдайте разрешения:** доступ ко всем файлам (`All Files Access`) и микрофон при использовании голосового чата *(опционально: Shizuku/Sui для команд ADB)*.
3. **Установите инструменты:**
   ```bash
   pkg update && pkg install git python nodejs
   # Опционально: установка ARM64 Ghidra 12.1.4
   craft-ghidra-setup
   ```

---

### Сборка из исходников

```bash
# Стандартная сборка (dist/antigravity.apk)
bash build.sh

# Сборка с обходом региональных ограничений (dist/antigravity-region-bypass.apk)
bash build.sh --region-bypass

# Проверка патчей и самотестирование bus
bash build.sh --dry-run
bash bus/selftest
```

---

### Контакты

* Gmail: `quadada819919@gmail.com`
* QQ Mail: `2582794707@qq.com`

---

### Источники и благодарности

Проект сохраняет все лицензии и уведомления об авторстве (см. [LICENSE](LICENSE) и [NOTICE](NOTICE)):

* **Базовая архитектура хоста Android:** [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android) (Apache License 2.0).
* **Инженерные доработки v2.29.0 – v2.41.1:** **[Yhoanes](https://github.com/Yhoanes)** — [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android) (Rust `agy-box`, Smart Android Marketplace, Craft Anything + ARM64 Ghidra 12.1.4, Live Voice, USB-C OTG, i18n, Backup & Restore, SAF `DocumentsProvider`, Sui/Shizuku, OTA и патчи совместимости — некоммерческая лицензия с обязательным указанием авторства).
* **Ядро `language_server`:** официальный Linux ARM64 релиз [Google Antigravity](https://antigravity.google) (`2.41.1`).

---

### Отказ от ответственности и лицензия

> [!IMPORTANT]
> * **Неофициальный проект:** независимая сборка сообщества, не связанная с Google LLC.
> * **Некоммерческое использование:** компоненты из [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android) распространяются по Части I файла [LICENSE](LICENSE) только для личного, учебного и некоммерческого использования с сохранением `LICENSE`, `NOTICE` и ссылок на авторов. Базовый код `werdio325-png/antigravity-android` остаётся под Apache License 2.0 (Часть II).
> * **Использование на свой риск:** ПО предоставляется «КАК ЕСТЬ» (AS-IS) без гарантий. Пользователь сам несёт ответственность за соблюдение условий использования Google Antigravity и местного законодательства.

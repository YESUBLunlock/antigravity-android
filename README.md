<div align="center">

  <p>
    <b>English</b> &nbsp;&bull;&nbsp; <a href="README.zh-CN.md">简体中文</a> &nbsp;&bull;&nbsp; <a href="README.ru.md">Русский</a>
  </p>

  <br/>

  <img src="docs/assets/logo.png" alt="Antigravity" width="88" height="88" style="border-radius: 20px;" />

  # Antigravity for Android

  **Local AI development environment running on Android (ARM64).**

  [![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://android.com)
  [![Arch](https://img.shields.io/badge/ARM64-v8.0--A%2B-blue?style=flat-square)](https://arm.com)
  [![Release](https://img.shields.io/badge/Version-2.41.1-blueviolet?style=flat-square)](https://github.com/YESUBLunlock/antigravity-android-new/releases)
  [![Core](https://img.shields.io/badge/Core-2.41.1-0ea5e9?style=flat-square)](https://antigravity.google)
  [![License](https://img.shields.io/badge/License-BY--NC%20%2F%20Apache_2.0-orange?style=flat-square)](LICENSE)

  <br/>

  <img alt="Antigravity for Android Interface" src="docs/assets/hero_home.jpg" width="100%" style="border-radius: 12px; border: 1px solid rgba(128,128,128,0.2);" />

</div>

---

### Overview

**Antigravity for Android** packages official Google Antigravity (Linux ARM64 `2.41.1`) as a standalone Android APK running directly in Android userspace (Bionic + bundled glibc loader) without PRoot, chroot, or virtualization.

This repository integrates features from both [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android) and [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android), keeping a consistent debug signing key for in-place upgrades, a Desktop Mode toggle, and working `2.41.1` builds for both standard and `--region-bypass` editions.

---

### Features Included

* **Core `2.41.1` & Android Compatibility (`go1.28-20261207-RC00`):**
  * Android 7–16 seccomp patches (`faccessat2`, `fchmodat2`, `pidfd_open`, `copy_file_range`).
  * Terminal sandbox fixes: `CONFIG_USER_NS=n` detection (`exebox.userNamespacesBlocked`) plus `RunCommandHandler.isSandboxEnabled` bypass so `run_command` never hits `libloader.so: invalid argument`.
  * ARMv8.0-A compatibility: `SIGILL` preservation (`rt_sigaction`/`setsig`/`rtsigprocmask`) paired with pure ARMv8.0-A `liblse_compat.so` (`SA_ONSTACK`, LSE/RDM/FCMA emulation).
  * Optional `--region-bypass` build: updated for `2.41.1` with CLI gate, register-agnostic `PersonalAuthValidator.Validate`, and Voice gate patches.
* **Native Rust `agy-box` Runtime:**
  * Single ARM64 binary providing parallel `pkg` package management (`git`, `python`, `nodejs`, `clang`, `openjdk-21`), zero-Python `agy-daemon` scheduler, `agy-fix-paths`, `agy-notify`, and direct tool symlinks.
  * Includes `libagy-go-dns.so` (Bionic Go DNS bridge) and pre-bundled Java TLS `cacerts`.
* **UI & Productivity:**
  * Multi-language UI: 16 upstream `i18n` locales plus 6 Android UI packs (English, Simplified/Traditional Chinese, Russian, Spanish, and Arabic with RTL composer fixes).
  * Live Voice Chat (WebRTC/WebAudio microphone bridge) and native `webp_encoder` / `webm_encoder`.
  * Gemini API Key (BYOK) in Settings -> Models with in-app core relaunch, Desktop Mode toggle in Appearance settings, chat toolbar toggles, mobile Overview popover, Backup & Restore, and ConnectRPC/WebSocket background stream resume (`ws-resume`).
  * Smart Android Marketplace (`Built for Android` shelf + official plugin OAuth flow), PDF.js viewer workers, and bundled **Craft Anything (302 Rust MCP tools) + native Android ARM64 Ghidra 12.1.4** (`decompile`/`sleigh` + `craft-ghidra-setup`).
* **Device Integration:**
  * Universal Sui (Magisk/KernelSU/APatch), official Shizuku, and Shizuku-fork support (`rish_agy.dex` + `ShizukuProvider`).
  * SAF `DocumentsProvider` for rootless external file access to workspace files (credentials and internal runtime files excluded).
  * Loopback USB-C OTG Bridge (`127.0.0.1:45159`) for rootless ADB, Fastboot, and USB-Serial UART.
  * Smart WakeLock, notification Stop action, idle auto-stop controls, and flavor-aware in-app OTA updater pointing to GitHub Releases.

---

### Quick Start

1. **Download APK** from [Releases](https://github.com/YESUBLunlock/antigravity-android-new/releases):
   * `antigravity.apk` — standard build (keeps original Google account/region checks).
   * `antigravity-region-bypass.apk` — build with account eligibility and voice gate patches.
2. **Grant Permissions:** Grant `All Files Access` for storage; grant microphone permission if using Live Voice Chat. *(Optional: enable Shizuku or Sui for ADB shell operations)*.
3. **Install Runtimes** in the terminal or via the agent:
   ```bash
   pkg update && pkg install git python nodejs
   # Optional: set up native ARM64 Ghidra 12.1.4 headless decompiler
   craft-ghidra-setup
   ```

---

### Building & Testing

Host tools required: `aapt`, `javac`/`java` (JDK 17 or 21; auto-detected under `$PREFIX/lib/jvm` on Android), `zipalign`, `apksigner`, `zip`, `unzip`, `python3`, `gzip`, `file`, `sha256sum`.

```bash
# 1. Build standard release APK (dist/antigravity.apk)
bash build.sh

# 2. Build region-bypass APK (dist/antigravity-region-bypass.apk)
bash build.sh --region-bypass

# 3. Build developer edition (com.agy.dev, port 45158 -> dist/antigravity-dev.apk)
bash build.sh --dev

# 4. Dry-run patch checks and bus selftest
bash build.sh --dry-run
bash bus/selftest
```

Builds sign with `tools/debug.keystore` by default (override via `~/.keys/signing.env` or `KEYSTORE`).

---

### Repository Structure

```text
antigravity-android-new/
├── app/                     # Android host app (WebView, OAuth, Backup, OTA, USB OTG, SAF, Sui/Shizuku, Power)
├── build/                   # Gradle-free build pipeline (phases 00–09b, gen_android_config.py)
├── bus/                     # Modular runtime environment bus & selftest
├── config/                  # App/path/signing config (app.env, paths.env, tools.env)
├── core/                    # Upstream ARM64 language_server archive, glibc libs, liblse_compat.so, tools, seeds
├── docs/                    # Architecture, build, patch, SAF, and bus documentation + screenshots
├── env/                     # Bionic toolchain, Rust agy-box source & binary, libagy-go-dns, pkg, bootstrap
├── patches/                 # AArch64 binary patcher (seccomp, userns, sandbox, resolv, sigill, failfast, gates)
├── plugins/craft-anything/  # Craft Anything Rust MCP server & native Android ARM64 Ghidra 12.1.4 binaries
├── skills/                  # Android environment skill instructions
├── tools/                   # android.jar, r8.jar, and default debug keystore
├── web/                     # WebView bundle, patch_main.py, 16 i18n packs, PDF.js, catalog & UI patches
├── build.sh                 # Root build entry point
├── LICENSE                  # Non-Commercial & Mandatory Attribution + Apache 2.0 license
└── NOTICE                   # Attribution and third-party notices
```

---

### Origin & Attribution

This repository is a community integration build that preserves all upstream licenses and attribution notices (see [LICENSE](LICENSE) and [NOTICE](NOTICE)):

* **Foundational Android Host:** Derived from [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android) (Apache License 2.0).
* **v2.29.0 – v2.41.1 Engineering & Features:** Derived from **[Yhoanes](https://github.com/Yhoanes)** at [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android) (Rust `agy-box`, Smart Android Marketplace, Craft Anything + ARM64 Ghidra 12.1.4, Live Voice, USB-C OTG bridge, i18n, Backup & Restore, SAF `DocumentsProvider`, universal Sui/Shizuku bridge, OTA updater, and runtime compatibility patches — licensed under Yhoanes's Non-Commercial & Mandatory Attribution terms).
* **Upstream Core Binary:** Embedded Linux ARM64 `language_server` from official [Google Antigravity](https://antigravity.google) (`2.41.1`).
* **Third-Party Components:** PDF.js (Mozilla Foundation, Apache License 2.0).

---

### Disclaimer & License Notice

> [!IMPORTANT]
> * **Unofficial Project:** This is an independent community build and is **not** affiliated with, endorsed by, or sponsored by Google LLC.
> * **Non-Commercial & Attribution Terms:** Modifications and assets originating from [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android) are governed by Part I of [LICENSE](LICENSE): **personal, educational, research, and non-commercial use only**. Commercial distribution, paid redistribution, or removal of author attribution is prohibited, and copies must retain `LICENSE` and `NOTICE` intact. Foundational upstream code from `werdio325-png/antigravity-android` remains under Apache License 2.0 (Part II of `LICENSE`).
> * **Use at Your Own Risk:** Provided "AS IS" without warranty of any kind. Users assume all risk for account restrictions, data loss, or device issues (including from `antigravity-region-bypass.apk`) and are responsible for complying with Google Antigravity's Terms of Service and local laws.

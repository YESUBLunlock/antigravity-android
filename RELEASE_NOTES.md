# Release Notes

## v2.41.1 (versionCode 61)

Integrated release combining upstream Google Antigravity `2.41.1` (`go1.28-20261207-RC00`) with features from both [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android) and [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android).

### What's Included

- **Core `2.41.1` & Binary Patches (`patches/`):**
  - Android 7–16 seccomp patches: `faccessat2` (`439 -> 48`), `fchmodat2` (`452 -> 53`), `pidfd_open` (`434 -> ENOSYS`), and `copy_file_range` (`285 -> ENOSYS`).
  - Android terminal sandbox fixes in both editions: `exebox.userNamespacesBlocked` (`CONFIG_USER_NS=n`) + `RunCommandHandler.isSandboxEnabled -> false`.
  - ARMv8.0-A compatibility: `SIGILL` preservation (`rt_sigaction`, `setsig`, `rtsigprocmask`), `.preinit_array` fail-fast/atomic patch, and pure ARMv8.0-A `liblse_compat.so` (`SA_ONSTACK`).
  - Updated `--region-bypass` patch group for `2.41.1`: CLI gate (2 sites), register-agnostic `PersonalAuthValidator.Validate` (1 site), `isVoiceRelayEnabled` / `isVoiceAllowedIn`, and `ResolveRequestAgentConfig` Sites 1 & 2 with dynamic `pclntab` BL resolution.
- **Native Rust `agy-box` & Toolchain (`env/`, `bus/`, `plugins/`):**
  - Single-binary Rust `agy-box` (`pkg`, `agy-daemon`, `agy-notify`, `agy-fix-paths`, direct runtime symlinks), `libagy-go-dns.so`, and bundled Java TLS `cacerts`.
  - Craft Anything (302 Rust MCP tools) + native Android ARM64 Ghidra 12.1.4 (`decompile`, `sleigh`, `craft-ghidra-setup`).
  - Smart Android Marketplace V3 (`Built for Android` shelf + official plugin OAuth flow) and PDF.js viewer workers.
- **Android Host & UI (`app/`, `web/`):**
  - Multi-language UI (16 official `i18n` locales + 6 Android UI packs including Chinese and Arabic RTL composer fixes).
  - Live Voice Chat (WebRTC/WebAudio bridge + native `webp_encoder`/`webm_encoder`).
  - Gemini API Key (BYOK) in Settings -> Models with in-app core relaunch.
  - Desktop Mode toggle in Appearance settings (`web/src/patches/desktop_mode/desktop_mode.js`).
  - Backup & Restore, SAF `DocumentsProvider`, loopback USB-C OTG Bridge (`127.0.0.1:45159`), universal Sui/Shizuku/Shizuku-fork support (`rish_agy.dex`), Smart WakeLock & idle auto-stop controls, and ConnectRPC/WebSocket background stream resume (`ws-resume`).
  - In-app OTA updater configured for `YESUBLunlock/antigravity-android-new` with flavor-aware selection (`antigravity.apk` vs `antigravity-region-bypass.apk`).
  - Signed with consistent `tools/debug.keystore` for in-place upgrade over previous `com.agy` installs.

### Artifacts

- `antigravity.apk` — Standard build (`com.agy`, port `45157`, no region bypass).
- `antigravity-region-bypass.apk` — Region bypass build (`com.agy`, port `45157`, includes eligibility & voice gate patches).
- `SHA256SUMS.txt` — SHA-256 checksums for both APKs.

### Attribution & License

Derived from [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android) (Apache-2.0) and [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android) (Non-Commercial & Mandatory Attribution / Apache-2.0). See [LICENSE](LICENSE) and [NOTICE](NOTICE). Provided "AS IS" for personal, educational, and non-commercial use only.

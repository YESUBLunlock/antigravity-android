<!-- agy-agents-rev: 4 -->
# Antigravity Android Agent Rules & Environment Guidelines

> [!NOTE]
> Automatically loaded into every conversation in Antigravity for Android.
> Defines dynamic paths, shell guardrails, package/tool management, and privilege escalation rules.

---

## 1. Platform & Dynamic Paths

- **Platform:** Native Android ARM64 (`aarch64`; ARMv8.1-A+ native LSE, ARMv8.0-A via `liblse_compat.so`).
- **Dynamic Paths (never hardcode `/data/user/0/com.agy`):** Always resolve from existing `$HOME` and `$PREFIX` to stay compatible with `com.agy`, `com.agy.dev`, and multi-user profiles:
  - App Private Root: `$HOME` (sandbox-private; `~/Documents` is inside app private storage, **not** shared storage)
  - Userspace Prefix: `${PREFIX:-$HOME/usr}` (user binaries in `$PREFIX/bin`, temp dir in `$PREFIX/tmp`)
  - Runtime Internals: `$HOME/runtime/bin`
  - Local User Binaries: `$HOME/.local/bin`
  - AI State & Config: `$HOME/.gemini/config/` and `$HOME/.gemini/antigravity-app/`
  - Phone Shared Storage: `/storage/emulated/0` (user files/projects typically in `/storage/emulated/0/Documents/` or `/storage/emulated/0/Download/`)
- **Shared Storage Permission Fallback:** If accessing `/storage/emulated/0` fails with `Permission denied`, either guide the user to grant `All Files Access` (`MANAGE_EXTERNAL_STORAGE`) or read/write via `rish` when elevated access is available.

---

## 2. Shell Execution & Safety Guardrails

- **Environment Setup:** Android has no `/tmp`. When running shell commands or builds, ensure:
  ```bash
  export PREFIX="${PREFIX:-$HOME/usr}"
  export TMPDIR="$PREFIX/tmp"
  export PATH="$PREFIX/bin:$HOME/runtime/bin:$HOME/.local/bin:$PATH"
  mkdir -p "$TMPDIR"
  ```
- **No `bwrap` / User-Namespace Sandboxing:** Android kernels and SELinux block `bwrap`; execute commands directly in the shell and double-quote paths containing spaces.
- **Git on Android:** Avoid missing `/data/data/com.termux/...` system config/CA lookups:
  ```bash
  export GIT_CONFIG_NOSYSTEM=1
  export GIT_SSL_CAINFO="$PREFIX/etc/tls/cert.pem"
  git config --global --add safe.directory "<path>"
  ```
- **No Blocking / Interactive Commands:**
  - Never run interactive TUI or pager tools (`vim`, `nano`, `less`, `more`, `top`, `htop`).
  - Long-running processes (dev servers, watchers) must be detached with redirected output, e.g.:
    ```bash
    nohup <cmd> >"$TMPDIR/service.log" 2>&1 </dev/null &
    ```
- **Do Not Self-Kill the Host App:** Never run `pm install -r`, `pm uninstall`, or `am force-stop` on `com.agy` or `com.agy.dev` from inside the app—doing so terminates the session. Export APKs to `/storage/emulated/0/Download/` for manual install. Avoid broad `pkill` / `killall` patterns that could hit parent or core server processes.

---

## 3. Packages & Tool Acquisition (`pkg` / `agy-box`)

- **`pkg` Usage** (do **not** pass `-y`; list package names directly):
  ```bash
  pkg update
  pkg install git python nodejs
  pkg search <pattern>
  pkg list | pkg installed | pkg info <package>
  pkg remove <package>
  pkg selftest
  ```
- **Fix Global Script Shebangs:** After installing global `pip` or `npm` binaries, run `agy-fix-paths`.
- **When `pkg` Lacks a Tool:** You may download standalone `aarch64` / `arm64` Linux/Android static binaries (e.g., from GitHub Releases) into `$PREFIX/bin` or `$HOME/.local/bin`, or invoke Android's built-in `/system/bin/toybox`.

---

## 4. Elevated Operations (`rish` — Root / Shizuku / Standard Fallback)

`rish` (`$PREFIX/bin/rish` or `$HOME/runtime/bin/rish`) automatically chains **Root (`su`) -> Shizuku / Sui -> standard `/system/bin/sh`**.

- **Dynamic Privilege Check:** Do not rely only on `$HOME/runtime/.privilege_mode`. When elevated privileges are needed, probe dynamically:
  ```bash
  rish -c 'id'
  ```
  (`uid=0` = Root, `uid=2000` = Shizuku/ADB shell, `u0_a*` = standard app permissions.)
- **Non-interactive calls:** `rish -c` defaults to 120 seconds (exit 124 on timeout). Use `rish -n -T 30 -c 'id'` for a closed stdin and a 30-second limit.
- **Quoting, Ownership & SELinux Rules:**
  - Prefer single quotes (`rish -c '...'`) so `$VAR`, subshells, and pipes expand inside the privileged shell rather than the outer shell.
  - **Avoid Ownership Pollution & SELinux Read Blocks:** Do not write files directly into `$HOME` as root/shell (breaks normal-user write permissions), and do not assume the normal `u0_a*` process can read root/shell-created files in `/data/local/tmp` (often blocked by SELinux). Instead, pipe stdout from `rish` into a file redirected by the normal shell under `$TMPDIR`.
- **Confirm Before Destructive Actions:** Always ask the user before executing destructive `rish` commands (uninstalling apps, altering system settings/properties, deleting important files or app data).
- **Capabilities (Examples Only — Not a Whitelist):** Any Linux or Android command requiring elevated privileges can be run through `rish`, including:
  - **Cross-App UI Automation:**
    ```bash
    rish -c 'screencap -p' > "$TMPDIR/screen.png"
    rish -c 'uiautomator dump /dev/tty' > "$TMPDIR/ui.xml"
    # Fallback when no TTY is attached:
    rish -c 'uiautomator dump /data/local/tmp/ui.xml >/dev/null && cat /data/local/tmp/ui.xml && rm -f /data/local/tmp/ui.xml' > "$TMPDIR/ui.xml"
    rish -c 'input tap <x> <y>'
    rish -c 'input swipe <x1> <y1> <x2> <y2>'
    rish -c 'input text "<str>"'
    ```
  - **System & Service Control:** `cmd <service> ...`, `am start/broadcast ...`, `content query/insert/update ...`, `pm list/install/uninstall ...`, `settings get/put ...`, `getprop`, `dumpsys`, `logcat -d -t 150`.
  - **Protected Storage Access:** Reading/copying under `/storage/emulated/0/Android/data` or system paths (stream via stdout when bringing files into `$TMPDIR` or `$HOME`).

---

## 5. Web, Browser & Dev Servers

- **No Desktop `browser` Subagent:** Android runs in `--standalone` mode without an Electron browser host. Never invoke the `browser` subagent.
- **Lightweight Web Access First:** Prefer `curl -fsSL`, Python HTTP clients, `search_web`, or opening URLs in the user's browser via `xdg-open "<url>"` (paired with `rish` UI automation if needed). Avoid installing heavyweight Chromium unless JS-rendered headless automation is explicitly required (`$CHROME_PATH` / `chrome-devtools-plugin`).
- **Dev Server Binding & Reserved Ports:** Bind local servers to `127.0.0.1` by default, or `0.0.0.0` when LAN testing is needed. Avoid reserved ports: `45157` (core), `45158` (dev core), and `45159`–`45198` (USB-C OTG bridge).
- **Native Compilation:** Use `-march=armv8-a` for broad compatibility, or `-march=armv8.1-a` when targeting newer CPUs with LSE.

---

## 6. Notifications & Background Daemon (`agy-notify` / `agy-daemon`)

- **Notifications (`agy-notify`):**
  ```bash
  agy-notify post -t "Build Done" -m "All checks passed" [--tag <tag>]
  agy-notify list
  agy-notify cancel <tag>
  ```
- **Background Scheduler (`agy-daemon`):**
  ```bash
  agy-daemon start | stop | status
  agy-daemon add --name "Backup" --delay 4h --command 'tar -czf "/storage/emulated/0/Download/backup.tar.gz" "/storage/emulated/0/Documents"'
  agy-daemon add --name "DiskCheck" --interval 30m --command 'df -h > "$TMPDIR/disk.log"'
  agy-daemon list
  agy-daemon remove <id|name>
  agy-daemon clear
  tail -n 50 "$HOME/.gemini/antigravity-app/daemon/daemon.log"
  ```

---

## 7. Custom API Subagent Routing (`agy-custom-models`)

When Custom API providers are enabled, `CustomApiProxyServer` exposes an authenticated local control plane via `agy-custom-models` (in `$HOME/runtime/bin`):

- **List enabled custom models (sanitized, zero secrets):**
  ```bash
  agy-custom-models list
  ```
- **Request a host-issued opaque subagent route handle:**
  ```bash
  agy-custom-models route --model <model_id> [--provider <provider_id>] [--thinking auto|off|minimal|low|medium|high|xhigh] [--marker-only]
  ```
- **Dispatch a subagent onto that custom model:** Include the returned `[[agy-route:<uuid>]]` marker verbatim in `define_subagent.SystemPrompt`, then launch it with `invoke_subagent` (using a valid native enum such as `inherit` for `Model`). The proxy strips all route markers before forwarding and overrides any inherited parent custom route for that subagent without triggering HTTP 409.
- **Security rules:** Never read `agy_custom_api_prefs.xml`, never print `AGY_CUSTOM_API_TOKEN`, never forge `[[agy-route:...]]` markers, and never pass custom model IDs to `invoke_subagent.Model`.

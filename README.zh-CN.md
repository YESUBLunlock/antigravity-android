<div align="center">

  <p>
    <a href="README.md">English</a> &nbsp;&bull;&nbsp; <b>简体中文</b> &nbsp;&bull;&nbsp; <a href="README.ru.md">Русский</a>
  </p>

  <br/>

  <img src="docs/assets/logo.png" alt="Antigravity" width="88" height="88" style="border-radius: 20px;" />

  # Antigravity for Android

  **运行在 Android（ARM64）上的本地 AI 开发工具。**

  Android 7+ · ARM64 · Core 2.41.1 · [标准版构建 2.41.2-fix8](https://github.com/YESUBLunlock/antigravity-android/actions/workflows/standard-apk.yml) · [正式发布](https://github.com/YESUBLunlock/antigravity-android/releases)

</div>

---

### 项目简介

**Antigravity for Android** 将官方 Google Antigravity（Linux ARM64 `2.41.1`）移植为独立 Android APK，直接运行在 Android 用户空间（Bionic + 内嵌 glibc 加载器）中，无需 PRoot、chroot 或虚拟机。

本仓库整合了 [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android) 与 [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android) 的功能，保留了统一签名（支持覆盖安装保留数据）、桌面模式开关、以及适配 `2.41.1` 的标准版与地区限制绕过版双版本构建。

### 界面预览

以下为界面渲染图，并非真机截图。可用模型取决于账号和 API 服务商。

<p align="center">
  <a href="docs/assets/screenshots/tablet-home.png"><img src="docs/assets/screenshots/tablet-home.png" width="96%" alt="平板横屏" /></a>
  <br/><strong>平板横屏</strong>
</p>

平板横屏时，对话列表和聊天内容并排显示。手机竖屏时，点左上角菜单即可展开侧栏、切换对话。

<p align="center">
  <a href="docs/assets/screenshots/phone-home.png"><img src="docs/assets/screenshots/phone-home.png" width="39%" alt="手机竖屏" /></a>
  &nbsp;&nbsp;
  <a href="docs/assets/screenshots/model-picker.png"><img src="docs/assets/screenshots/model-picker.png" width="39%" alt="模型选择" /></a>
  <br/><strong>手机竖屏 &nbsp; · &nbsp; 模型选择</strong>
</p>

在**设置 → 外观 → 界面风格**中选择**原版**、**上游**（扩大触控区域）或**本仓库**（石墨灰与蓝绿配色）。深浅模式可单独设置。

在**设置 → 模型**中配置 **Custom API** 后，自定义模型会在聊天模型菜单中独立分组，不替换原有选项。打开 **Orchestrator（编排器）** 可选择规划模型，执行模型留空时跟随规划模型。

---

### 包含功能

* **核心与底层兼容（`2.41.1` / `go1.28-20261207-RC00`）：**
  * Android 7–16 seccomp 补丁（`faccessat2`、`fchmodat2`、`pidfd_open`、`copy_file_range`）。
  * Android 终端沙盒适配：`CONFIG_USER_NS=n` 检测修复（`exebox.userNamespacesBlocked`）与 `RunCommandHandler.isSandboxEnabled` 禁用补丁，避免终端命令触发 `libloader.so: invalid argument`。
  * ARMv8.0-A 兼容：`SIGILL` 信号保留（`rt_sigaction`/`setsig`/`rtsigprocmask`）+ 纯 ARMv8.0-A `liblse_compat.so`（`SA_ONSTACK`、LSE/RDM/FCMA 模拟）。
  * 可选 `--region-bypass` 补丁：适配 `2.41.1` 的 CLI、`PersonalAuthValidator.Validate` 账号校验及实时语音开关补丁。
* **Rust `agy-box` 运行时工具集：**
  * 单二进制提供多线程 `pkg` 包管理（支持安装 `git`、`python`、`nodejs`、`clang`、`openjdk-21` 等）、无 Python 依赖的 `agy-daemon` 后台任务调度、`agy-fix-paths`、`agy-notify` 系统通知与直接工具软链。
  * 内置 `libagy-go-dns.so`（Bionic Go DNS 桥接）与预置 Java TLS `cacerts`。
* **界面与交互功能：**
  * 多语言界面：内置官方 16 种 `i18n` 语言包与 6 种 Android UI 翻译（含简体中文、繁体中文、英语、俄语、西班牙语、阿拉伯语 RTL 输入修正）。
  * 实时语音对话（WebRTC/WebAudio 麦克风权限桥接）与原生 `webp_encoder` / `webm_encoder`。
  * 模型与设置：支持设置页填入自有 **Gemini API Key (BYOK)** 并应用内一键重启核心；提供**桌面模式**开关（Appearance 设置）、聊天工具栏开关、移动端 Overview 浮窗、应用内备份与还原、以及 ConnectRPC/WebSocket 切后台流恢复（`ws-resume`）。
  * 插件市场与逆向工具：内置 **Smart Android Marketplace**（含 `Built for Android` 分区与官方插件 OAuth 登录）、PDF.js 渲染、以及 **Craft Anything（302 个 Rust MCP 工具）+ 原生 Android ARM64 Ghidra 12.1.4**（`decompile`/`sleigh` + `craft-ghidra-setup`）。
* **系统集成与工具：**
  * 通用提权支持：兼容 **Sui（Magisk/KernelSU/APatch）**、官方 **Shizuku** 及 Shizuku 分支（`rish_agy.dex` + `ShizukuProvider`）。
  * **SAF `DocumentsProvider`：** 支持外部文件管理器或编辑器免 Root 访问应用内项目目录（已排除凭证与内部运行文件）。
  * **USB-C OTG 桥接（`127.0.0.1:45159`）：** 免 Root 通过 USB-C OTG 进行 ADB / Fastboot / 串口通信。
  * **电源管理与应用内更新：** 按需唤醒锁、通知栏停止按钮、后台空闲自动停止；应用内检查 GitHub Releases 更新（自动区分标准版与地区绕过版），支持通过 Shizuku 静默安装或系统安装器更新。

---

### 快速开始

1. **下载 APK**（前往 [Releases](https://github.com/YESUBLunlock/antigravity-android/releases)）：
   * `antigravity.apk` — 标准版（保留 Google 原始账号与地区校验）。
   * `antigravity-region-bypass.apk` — 地区限制绕过版（包含账号资格与语音开关补丁）。
2. **授予权限：** 授予存储访问权限（`所有文件访问权限`）；如需使用语音对话，授予麦克风权限。*（可选：启动 Shizuku 或 Sui 以获得 ADB 权限）*。
3. **安装常用工具**（在终端或通过 Agent 执行）：
   ```bash
   pkg update && pkg install git python nodejs
   # 如需 Ghidra 12.1.4 无头反编译环境：
   craft-ghidra-setup
   ```

---

### 本地构建与验证

依赖工具：`aapt`、`javac`/`java`（JDK 17 或 21，Android 环境下自动检测 `$PREFIX/lib/jvm`）、`zipalign`、`apksigner`、`zip`、`unzip`、`python3`、`gzip`、`file`、`sha256sum`。

```bash
# 1. 构建标准版 APK (dist/antigravity.apk)
bash build.sh

# 2. 构建地区限制绕过版 APK (dist/antigravity-region-bypass.apk)
bash build.sh --region-bypass

# 3. 构建开发版 APK (com.agy.dev, 端口 45158 -> dist/antigravity-dev.apk)
bash build.sh --dev

# 4. 仅校验补丁与 bus 自检
bash build.sh --dry-run
bash bus/selftest
```

默认使用 `tools/debug.keystore` 签名（也可通过 `~/.keys/signing.env` 或环境变量 `KEYSTORE` 指定自定义密钥）。

---

### 仓库结构

```text
antigravity-android/
├── app/                     # Android 宿主应用（WebView、OAuth、备份、OTA、USB OTG、SAF、Sui/Shizuku、电源控制）
├── build/                   # 无 Gradle APK 构建脚本（phases 00–09b、gen_android_config.py）
├── bus/                     # 模块化运行时环境总线与自检脚本
├── config/                  # 应用配置（app.env、paths.env、tools.env）
├── core/                    # 上游 ARM64 language_server 压缩包、glibc 库、liblse_compat.so、工具脚本与初始化配置
├── docs/                    # 架构、构建、补丁、SAF 与总线技术文档
├── env/                     # Bionic 工具链、Rust agy-box 源码与二进制、libagy-go-dns、pkg 与 bootstrap
├── patches/                 # AArch64 二进制补丁流水线（seccomp、userns、sandbox、resolv、sigill、failfast、gates）
├── plugins/craft-anything/  # Craft Anything Rust MCP 服务与 Android ARM64 Ghidra 12.1.4 二进制
├── skills/                  # Android 环境规则技能文档
├── tools/                   # android.jar、r8.jar 与默认签名密钥
├── web/                     # WebView 界面包、patch_main.py、16 语种 i18n、PDF.js、市场目录与前端补丁
├── build.sh                 # 根目录构建入口
├── LICENSE                  # 开源与非商业署名许可协议
└── NOTICE                   # 归属与第三方组件声明
```

---

### 联系方式

* Gmail：`quadada819919@gmail.com`
* QQ 邮箱：`2582794707@qq.com`

---

### 来源与致谢

本项目为社区二次整合与维护版本，保留原有许可及完整署名声明（详见 [LICENSE](LICENSE) 与 [NOTICE](NOTICE)）：

* **基础 Android 宿主架构：** 源自 [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android)（Apache License 2.0）。
* **v2.29.0 – v2.41.1 扩展功能与工程实现：** 源自 **[Yhoanes](https://github.com/Yhoanes)** 的 [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android)（包括 Rust `agy-box`、Smart Android Marketplace、Craft Anything + ARM64 Ghidra 12.1.4、实时语音、USB-C OTG 桥接、多语言 i18n、备份还原、SAF `DocumentsProvider`、Sui/Shizuku 通用桥接、OTA 更新框架及底层兼容补丁，遵循其非商业与强制署名许可条款）。
* **上游核心二进制：** 内嵌的 Linux ARM64 `language_server` 源自 Google 官方发布的 [Google Antigravity](https://antigravity.google)（`2.41.1`）。
* **第三方组件：** PDF.js（Mozilla Foundation，Apache License 2.0）。

---

### 免责声明与许可说明

> [!IMPORTANT]
> * **非官方项目：** 本项目为社区开源整合版本，与 Google LLC 或 Antigravity 官方团队无任何关联、背书或从属关系。
> * **非商业用途与署名要求：** 本仓库包含源自 [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android) 的代码与资源，受 [LICENSE](LICENSE) 第一部分约束：**仅限个人、学习、研究及非商业用途**，禁止任何形式的商业销售、付费分发或移除原作者署名；再分发时必须保留 `LICENSE` 与 `NOTICE` 文件及原作者链接。源自 `werdio325-png/antigravity-android` 的基础部分继续适用 Apache License 2.0（见 `LICENSE` 第二部分）。
> * **风险自负：** 本软件按“原样”（AS-IS）提供，不作任何明示或暗示的担保。因使用本软件或修改版构建（包括 `antigravity-region-bypass.apk`）产生的账号限制、数据损失或设备问题，由使用者自行承担责任。请遵守 Google Antigravity 服务条款及当地法律法规。

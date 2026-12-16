<div align="center">

  <p>
    <a href="README.md">English</a> &nbsp;&bull;&nbsp; <b>简体中文</b> &nbsp;&bull;&nbsp; <a href="README.ru.md">Русский</a>
  </p>

  <br/>

  <img src="docs/assets/logo.png" alt="Antigravity" width="88" height="88" style="border-radius: 20px;" />

  # Antigravity for Android

**运行在 Android & ARM64 上的本地 AI 开发工具。**

  [![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://android.com)
  [![Arch](https://img.shields.io/badge/ARM64-v8.0--A%2B-blue?style=flat-square)](https://arm.com)
  [![Release](https://img.shields.io/badge/Version-2.5.0-blueviolet?style=flat-square)](https://github.com/YESUBLunlock/antigravity-android/releases)
  [![Core](https://img.shields.io/badge/Core-2.41.1-0ea5e9?style=flat-square)](https://antigravity.google)
  [![License](https://img.shields.io/badge/License-Apache_2.0-orange?style=flat-square)](LICENSE)

  <br/>

  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/hero_dark.png">
    <source media="(prefers-color-scheme: light)" srcset="docs/assets/hero_light.png">
    <img alt="Antigravity 界面" src="docs/assets/hero_dark.png" width="100%" style="border-radius: 12px; border: 1px solid rgba(128,128,128,0.2);" />
  </picture>

</div>

---

### 项目简介

**Antigravity for Android** 把桌面端 Antigravity 的编码能力移植到了手机上。

无需 PRoot、chroot 或虚拟机，直接运行在原生 Android 用户空间（Bionic）中，直接读写本地存储并调用手机处理器。配合 Gemini 模型，可以在手机本地检索代码仓库、修改多文件代码、编译并运行测试。

---

### v2.5 更新内容

* **更新至 Core 2.41.1：** 移植官方 Antigravity ARM64 核心（`2.41.1-6030960702128128`），支持 `POST /auth/mint` 鉴权启动与核心内置界面直出，注入 Android 桥接和移动端适配脚本，提供标准版与地区限制绕过版。
* **Android 常见问题修复：** 通过 `RunCommandHandler.isSandboxEnabled` 补丁关闭不支持的桌面 Linux 沙盒（修复 Issues #40/#41 导致的 `libloader.so: invalid argument`），修复 Android 17 PTY 终端 `Connection lost`（PR #36），修复 SAF `Downloads` 目录路径解析（Issue #41），以及切回前台后的 ConnectRPC 流重连恢复。
* **模块化拆分：** 拆分为 6 个独立子模块（`modules/*`），各自附带测试脚本。
* **原生启动页：** 用 Canvas 绘制加载动画，省去约 40 MB 内存并加快启动。
* **桌面模式：** 在 *Appearance* 设置中增加开关，方便平板、外接键盘与 Samsung DeX 使用。
* **兼容 ARMv8.0-A：** 内置原子指令与 SIMD 模拟层（`liblse_compat.so`），兼容无硬件 LSE 的旧款 ARM64 处理器。
* **后台守护进程：** 内置 `agy-daemon`（内存占用 <10 MB），支持定时 cron、文件监听与任务队列。

---

### 主要功能

* **编码助手：** 规划任务、跨目录修改代码、执行终端命令并修复编译错误。
* **Shizuku 提权：** 无需 Root 即可通过 ADB Shell（`uid=2000`）安装 APK 和查看系统日志。
* **内置 `pkg` 包管理：** 从 Termux 仓库安装 `git`、`python`、`nodejs`、`clang` 等常用工具。
* **视图切换：** 默认手机触控布局，可随时切到桌面视图。
* **覆盖安装保留数据：** 使用统一签名密钥，升级 APK 时保留登录状态与本地项目。

---

### 快速开始

1. **下载 APK**（前往 [Releases](https://github.com/YESUBLunlock/antigravity-android/releases)）：
   * `antigravity.apk` — 标准发行版（保留 Google 原始账号校验）。
   * `antigravity-region-bypass.apk` — 地区限制绕过版（绕过账号资格校验）。
2. **授予存储权限**（`所有文件访问权限`）。*（可选：启用 Shizuku 以获得 ADB 权限）*。
3. **安装常用运行时**（在内置终端或通过 Agent 执行）：
   ```bash
   pkg update && pkg install git python nodejs
   ```

---

### 构建与测试

```bash
# 构建标准发行版 APK (dist/antigravity.apk):
bash build.sh

# 构建地区限制绕过版 APK (dist/antigravity-region-bypass.apk):
bash build.sh --region-bypass

# 运行全部 6 个模块的测试套件:
bash test_all_modules.sh
```

---

### 仓库结构

```text
antigravity/
├── config/             # 应用常量、环境路径与 Agent 全局规则
├── modules/            # 解耦的核心模块 (v2.4+)
│   ├── core/           # 二进制解包、glibc 加载器、shim 与 SHA-256 清单
│   ├── patches/        # 二进制补丁引擎（系统调用替换、resolv、SIGILL、沙盒禁用）
│   ├── io/             # 高性能 I/O 总线：事件代理、FIFO 管道与 Socket
│   ├── env/            # 路径解析器、诊断工具、Flight Recorder 日志与 CLI
│   ├── builder/        # 无 Gradle APK 构建器（javac、D8、aapt、zipalign、apksigner）
│   └── runner/         # 独立运行时装配、端口探测与 E2E 端到端测试
├── app/                # Android 宿主应用（原生启动页、WebView、系统桥接）
├── web/                # 轻量 Android WebView shim（Hub UI 由 Core 2.41.1 原生直出）
├── env/                # Bionic 用户空间、Termux 覆盖层、pkg 包管理器与 liblse_compat
├── docs/assets/        # 截图、横幅与架构图
├── build.sh            # 根目录 APK 构建脚本
└── test_all_modules.sh # 全部 6 个模块的测试入口
```

> [!TIP]
> `modules/`、`app/`、`web/` 与 `env/` 下的每个子模块均包含独立的 `README.md`，提供更深入的技术文档。

---

### 来源与致谢

* **Android 移植项目源头：** 本仓库基于 [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android) 进行二次移植与维护，保留其原有 Apache 2.0 开源许可及原作者架构设计，并适配更新至上游最新核心与 Android 稳定性修复。
* **上游核心来源：** 内嵌运行的核心二进制文件源自 Google 官方发布的 Linux ARM64 版 [Google Antigravity](https://antigravity.google)（`2.41.1`）。

---

### 免责声明

> [!IMPORTANT]
> * **非官方项目：** 本项目为社区开源移植版本，与 Google LLC 或 Antigravity 官方团队无任何关联、背书或从属关系。
> * **使用风险自负：** 本项目按“原样”（AS-IS）提供，不附带任何明示或暗示的担保。对于因使用本软件或修改版客户端（包括但不限于 `antigravity-region-bypass.apk`）而导致的账号受限、数据丢失或设备异常，开发者与贡献者不承担任何责任。
> * **合规义务：** 请仅在学习、研究及合法授权的场景下使用本项目，并严格遵守 Google Antigravity 服务条款及所在国家/地区的法律法规。如上游或权利方认为本项目存在任何合规或侵权问题，请提交 Issue 联系处理。

---

<div align="center">
  <sub>基于 <a href="LICENSE">Apache 2.0 协议</a> 开源</sub>
</div>

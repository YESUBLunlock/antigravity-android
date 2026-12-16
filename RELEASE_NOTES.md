# 更新记录

## v2.41.1-fix1（versionCode 62）

与官方 Google Antigravity Linux ARM64 `2.41.1` 对齐，整合 [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android) 与 [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android) 的功能与修复。

### 更新内容

- **版本对齐与修复：** 与官方核心 `2.41.1` 对齐，修复该版本下的地区限制绕过补丁与桌面命令沙盒报错问题，兼容 Android 7–16 及 ARMv8.0-A 处理器。
- **运行环境：** 内置 Rust 版 `agy-box`（`pkg` 包管理、`agy-daemon` 后台任务、`agy-notify` 通知与 `agy-fix-paths`）及 Bionic DNS 桥接。
- **逆向与插件：** 内置 Craft Anything（302 个 MCP 工具）与原生 ARM64 Ghidra 12.1.4（含 `craft-ghidra-setup` 安装脚本），支持 Android 插件市场与官方插件 OAuth 登录。
- **界面与日常功能：** 支持中文、英文、俄语、西班牙语、阿拉伯语等多语言界面、实时语音对话、设置页填写自有 Gemini API Key、外观页桌面模式开关、PDF 预览、备份与还原、切后台对话流恢复。
- **系统集成：** 支持 Sui / Shizuku 提权、SAF 外部文件访问（`DocumentsProvider`）、免 Root USB-C OTG 桥接、唤醒锁与空闲自动停止控制，以及按版本区分的应用内更新（指向 `YESUBLunlock/antigravity-android`）。
- **构建与覆盖安装：** 升级 GitHub Actions 插件版本消除 Node.js 20 弃用警告；使用统一签名密钥，可直接覆盖旧版 `com.agy` 安装。

### 发布文件

- `antigravity.apk` — 标准版（包名 `com.agy`，端口 `45157`）
- `antigravity-region-bypass.apk` — 地区限制绕过版（包名 `com.agy`，端口 `45157`）
- `SHA256SUMS.txt` — 两个安装包的 SHA-256 校验值

### 来源与许可

整合自 [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android)（Apache 2.0）与 [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android)（非商业与强制署名 / Apache 2.0）。详见 [LICENSE](LICENSE) 与 [NOTICE](NOTICE)。仅供个人学习、研究与非商业使用，按原样提供，不作任何担保。

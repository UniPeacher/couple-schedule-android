# 线条小狗 · 两人日程（离线同步版）🐾

> 本地优先 · 端到端加密实时同步 · 零依赖个人服务器的情侣日程共享小窝

这是一个**完全独立解耦**的 Android 客户端 + 开源同步后端方案：无需自己准备服务器即可作为纯离线 App 使用，也可随时一键接入公共中继或 5 分钟自建到免费 Cloudflare 账号，实现两个人之间的**毫秒级实时加密同步**。

独立包名为 `com.unipeacher.schedule.local`，可与原有的自建服务端版本**并存安装**，互不干扰。

---

## ✨ 核心特性

- **本地优先（Local-First）**：所有日程、留言、足迹手账、照片、纪念日、心愿、旅行清单、周期记录均存储在手机本地 SQLite 数据库中，断网也能秒开、随时记录。
- **端到端加密实时同步（E2EE）**：配对后，所有同步数据与媒体文件在离开手机前使用 **AES-256-GCM** 加密；中继服务器仅存储密文与哈希摘要，**绝对无法查看任何明文**。
- **双模式自由切换**：
  - **纯离线模式**：零网络请求，所有数据只留在本机，支持随时导出/导入完整 ZIP 备份。
  - **实时同步模式**：支持填入公共中继或自建 Cloudflare Workers 地址，通过 WebSocket + Durable Objects 实时双向推送。
- **隐私可控**：支持单独开关是否同步「周期记录」，关闭后敏感记录仅保留在本机。
- **无缝复用精致界面**：保留原版暖奶油/草莓牛奶粉双主题（浅色/深色/跟随系统）、实况照片（Motion Photo）浏览、月度时光胶囊等完整体验。
- **无本地 HTTP 端口**：通过 `WebViewClient.shouldInterceptRequest` + 异步 `Native Bridge`（兼容 `fetch` 与 `XMLHttpRequest` 二进制上传）直接访问本地数据库与文件流，零端口占用、零外部劫持风险。

---

## 🏗️ 架构概览

```text
+------------------------------------------+         +------------------------------------------+
|           Android 客户端 A               |         |           Android 客户端 B               |
|  WebView (HTML/CSS/JS + native_bridge)   |         |  WebView (HTML/CSS/JS + native_bridge)   |
|    │  shouldInterceptRequest (媒体流)    |         |    │  shouldInterceptRequest (媒体流)    |
|    │  apiRequestAsync (JSON / 上传)      |         |    │  apiRequestAsync (JSON / 上传)      |
|    ▼                                     |         |    ▼                                     |
|  本地 SQLite (Room) + 加密文件存储       |         |  本地 SQLite (Room) + 加密文件存储       |
|  EncryptedSharedPreferences (密钥/Token) |         |  EncryptedSharedPreferences (密钥/Token) |
|    │  AES-256-GCM 加解密                 |         |    │  AES-256-GCM 加解密                 |
+----+-------------------------------------+         +----+-------------------------------------+
     │  HTTPS / WSS (仅传输密文)                          │  HTTPS / WSS (仅传输密文)
     └──────────────────────────┬─────────────────────────┘
                                ▼
            +---------------------------------------+
            |  sync-server (Cloudflare Workers)     |
            |  - Durable Objects (SpaceRoom):       |
            |      严格单调 seq + WebSocket 广播    |
            |  - D1: 密文 SyncOp 日志 + token_hash  |
            |  - R2: 加密后的照片 / 实况媒体流      |
            +---------------------------------------+
```

---

## 🚀 快速开始

### 1. 安装 APK
从 GitHub Releases 下载最新 `couple-schedule-local-apk` 并安装到两台 Android 手机上（Android 包名 `com.unipeacher.schedule.local`）。

### 2. 创建空间或扫码配对
- **纯离线体验**：首次进入选择自己的角色（小金毛 / 小白狗）即可直接开始使用。
- **开启两人同步**：
  1. 在 **手机 A** 打开 **设置 → 💞 云端同步与备份 → 配对与同步服务器**；
  2. 选择「自建服务器」或中继模式并填入服务地址，点击「创建空间」生成配对二维码；
  3. 在 **手机 B** 打开同一页面点击「扫码加入」，扫描二维码即可自动完成密钥交换与历史数据拉取。

### 3. （可选）5 分钟自建 Cloudflare 后端
只需一个免费 Cloudflare 账号，即可拥有完全专属的同步服务器，详见：[docs/self-host-cloudflare.md](./docs/self-host-cloudflare.md)。

---

## 🔐 隐私与端到端加密说明

- **加密算法**：AES-256-GCM（256-bit 随机主密钥、每条记录与每次上传独立 12-byte 随机 IV、128-bit 认证标签）。
- **鉴权隔离**：服务器仅保存 `SHA-256(auth_token)`，校验采用常量时间比较；`e2ee_key` 仅通过面对面二维码交换，**永不上传服务器**。
- **媒体加密**：照片与实况视频在上传前完成本地封装与加密，以密文二进制对象存入 R2（按 `<spaceId>/<key>` 隔离）。
- **周期隐私**：设置中可关闭「同步周期记录」，关闭后相关记录绝不离开本机。
- 完整协议规范见：[docs/sync-protocol.md](./docs/sync-protocol.md)。

---

## 🛠️ 构建与永久签名指南

### GitHub Actions 自动构建
仓库内置 `.github/workflows/build-apk.yml`：
- 推送到 `main` 或手动触发 `workflow_dispatch`：自动执行 `sync-server` 类型检查/单元测试，并编译上传 APK Artifact（`couple-schedule-local-apk`）。
- 推送 `v*` 标签（如 `v1.0.0`）：自动打包并发布 GitHub Release。

### 配置永久 Release 签名（强烈推荐）
若不配置签名 Secrets，CI 会自动降级为 debug 签名（会导致更换构建环境后无法直接覆盖升级）。只需运行一次本地脚本即可生成永久 `.jks` 密钥：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\generate-keystore.ps1
```

然后将脚本输出的信息填入 GitHub 仓库的 **Settings → Secrets and variables → Actions**：

| Secret 名称 | 内容 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | 脚本生成并自动复制的单行 Base64 字符串 |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore 密码 |
| `ANDROID_KEY_ALIAS` | 密钥别名（默认 `couplesched`） |
| `ANDROID_KEY_PASSWORD` | Key 密码 |

> **重要**：请务必在仓库外部离线备份生成的 `.jks` 文件与密码，**切勿提交到 Git**（`.gitignore` 已默认忽略 `*.jks` / `*.keystore`）。

### 本地命令行构建

```bash
# 检查同步后端
cd sync-server
npm install && npm run typecheck && npm test

# 构建 Android APK（需 JDK 17 与 Gradle 8.7 / Android SDK）
cd ../android
gradle assembleRelease --stacktrace
```

---

## 📎 第三方贴纸与 IP 声明

本项目界面中用于个人学习与演示的装饰插画/表情素材（如 `assets/web/images/*` 中的小狗贴纸）版权归其各自原作者或品牌所有，本项目不对相关第三方美术素材主张任何著作权。

若计划公开二次分发、上架应用商店或用于商业用途，**请务必将 `android/app/src/main/assets/web/images/` 与应用启动图标替换为自有或经明确授权的素材**。

---

## 📄 开源协议

本项目代码部分采用 [MIT License](./LICENSE) 开源（Copyright © 2026 UniPeacher）。

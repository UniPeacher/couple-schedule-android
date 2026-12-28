# 5 分钟自建 Cloudflare Workers 同步后端指南

只需一个免费的 Cloudflare 账号，即可拥有完全属于你们两个人的**端到端加密实时同步服务器**——无需购买 VPS，无需配置 HTTPS 证书，日常双人使用远低于免费额度。

> 提示：即便不信任任何中继，客户端在上传前已完成 AES-256-GCM 加密，服务器只存储密文；自建部署还能获得独立域名与完全的数据主权。

---

## 前置准备

1. 一个 [Cloudflare](https://dash.cloudflare.com/) 免费账号（如需使用 R2 对象存储，按 Cloudflare 提示完成绑定验证即可，免费额度为 **10 GB 存储 / 月**）。
2. 本机安装 [Node.js 20+](https://nodejs.org/)。
3. 克隆本仓库并进入 `sync-server/` 目录：

```bash
git clone <你的仓库地址>
cd couple-schedule-android/sync-server
npm install
```

---

## 第 1 步：登录 Cloudflare

```bash
npx wrangler login
```

浏览器会弹出授权页面，点击 **Allow** 完成登录。

---

## 第 2 步：创建 D1 数据库与 R2 存储桶

分别执行以下两条命令：

```bash
# 1. 创建 D1 数据库（存放密文操作日志与空间元数据）
npx wrangler d1 create couple-schedule-sync-db

# 2. 创建 R2 存储桶（存放加密后的手账照片与实况视频）
npx wrangler r2 bucket create couple-schedule-sync-media
```

第一条命令会输出类似下面的信息，请记下其中的 `database_id`：

```toml
[[d1_databases]]
binding = "DB"
database_name = "couple-schedule-sync-db"
database_id = "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
```

---

## 第 3 步：填写 `database_id`

打开 `sync-server/wrangler.toml`，将占位符替换为你刚拿到的真实 `database_id`：

```toml
[[d1_databases]]
binding = "DB"
database_name = "couple-schedule-sync-db"
database_id = "替换为你自己的 D1 database_id"
```

> 如果你在第 2 步自定义了 R2 存储桶名称，也请同步修改 `wrangler.toml` 中的 `bucket_name`。

---

## 第 4 步：初始化数据库表结构

```bash
npm run db:init
```

该命令会自动执行 `wrangler d1 execute couple-schedule-sync-db --remote --file=./schema.sql`，创建 `spaces` 与 `sync_ops` 表及索引。

---

## 第 5 步：一键部署！

```bash
npm run deploy
```

部署成功后，终端会输出你的专属服务地址，形如：

```text
https://couple-schedule-sync.<你的子域>.workers.dev
```

---

## 第 6 步：验证服务并填入 App

在浏览器或终端访问健康检查接口：

```bash
curl https://couple-schedule-sync.<你的子域>.workers.dev/health
```

看到如下返回即表示部署成功：

```json
{"ok":true,"service":"couple-schedule-sync","version":"1.0.0"}
```

接着在两台手机的 App 中配置：

1. **手机 A（创建空间）**：打开 App → **设置** → **💞 云端同步与备份** → **配对与同步服务器** → 选择「自建服务器」→ 填入上述 `https://...workers.dev` 地址 → 点击「创建空间」，生成配对二维码。
2. **手机 B（扫码加入）**：点击「扫码加入」，扫描手机 A 上的二维码即可自动完成配对、密钥同步与历史数据拉取！

---

## 常见问题

### Q1：国内网络访问 `*.workers.dev` 较慢怎么办？
可以在 Cloudflare 控制台为该 Worker 绑定你自己的自定义域名（Worker → Settings → Domains & Routes → Add Custom Domain），无需改动客户端协议，只需在 App 中填入新域名即可。

### Q2：免费额度够两个人用吗？
完全绰绰有余：
- Cloudflare Workers：每天 100,000 次免费请求；
- SQLite-backed Durable Objects：支持免费计划且支持 WebSocket Hibernation（空闲不计费）；
- D1 数据库：免费 5 GB 存储与每天百万级读写；
- R2 对象存储：免费 10 GB 存储、无出口流量费。

### Q3：如何防止别人滥用我部署的 Worker 恶意创建大量空间？
`sync-server` 内置了按 IP 的内存级限流（10 分钟最多 20 次 `POST /v1/spaces`）。如果域名托管在 Cloudflare，建议在 **Security → WAF → Rate limiting rules** 中再为 `POST /v1/spaces` 添加一条全局限流规则。

### Q4：需要本地开发测试怎么办？
```bash
npm run db:init:local
npm run dev
npm run typecheck
npm test
```

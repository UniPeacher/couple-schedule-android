# Couple Schedule 实时同步后端（Cloudflare 免费版）

基于 **Cloudflare Workers + Durable Objects (SQLite) + D1 + R2** 的端到端加密（E2EE）实时同步服务端。服务端只存储加密密文和认证令牌的 SHA-256 哈希，不接触任何日程明文。

---

## 5 分钟部署到自己的 Cloudflare 免费账号

### 1. 环境准备

- 注册免费的 [Cloudflare 账号](https://dash.cloudflare.com/)（Workers Free 计划已支持 SQLite Durable Objects、D1 与 R2 免费额度）
- 本机安装 Node.js 20+

在 `sync-server/` 目录下执行：

```bash
npm install
npx wrangler login
```

### 2. 创建 D1 数据库并初始化表结构

```bash
npx wrangler d1 create couple-schedule-sync-db
```

复制终端输出的 `database_id`，填入 `wrangler.toml` 中的：

```toml
[[d1_databases]]
binding = "DB"
database_name = "couple-schedule-sync-db"
database_id = "粘贴你的 database_id"
```

然后初始化数据库表与索引：

```bash
npm run db:init
```

### 3. 创建 R2 存储桶（用于加密媒体附件）

```bash
npx wrangler r2 bucket create couple-schedule-sync-media
```

> 第一次使用 R2 需要在 Cloudflare 控制台激活一次 R2 免费套餐（提供 10GB 存储 / 免费读写额度）。如果你自定义了存储桶名称，同步修改 `wrangler.toml` 的 `bucket_name`。

### 4. 部署 Worker

```bash
npm run deploy
```

部署完成后，Wrangler 会输出你的服务地址，例如：

```text
https://couple-schedule-sync.<你的子域名>.workers.dev
```

### 5. 验证服务健康

打开浏览器或执行：

```bash
curl https://couple-schedule-sync.<你的子域名>.workers.dev/health
```

返回以下内容即表示部署成功：

```json
{ "ok": true, "service": "couple-schedule-sync", "version": "1.0.0" }
```

将服务地址填入 Android App 的同步设置中即可开始配对与实时同步。

---

## 本地开发与校验

```bash
npm run typecheck      # TypeScript 严格类型检查
npm test               # 运行认证、校验与协议模拟测试 (node:test)
npm run db:init:local  # 初始化本地 D1
npm run dev            # 启动本地 Wrangler 调试服务
```

## 接口一览

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| `GET` | `/health` | 无 | 健康检查 |
| `POST` | `/v1/spaces` | 无（按 IP 限流） | 创建加密空间（仅接收 `token_hash`） |
| `POST` | `/v1/spaces/:spaceId/ops` | `Bearer <token>` | 批量推送加密操作（单批最多 100 条，幂等去重） |
| `GET` | `/v1/spaces/:spaceId/ops?since=&limit=` | `Bearer <token>` | 按 `seq` 增量拉取（最多 500 条/页） |
| `GET` | `/v1/spaces/:spaceId/ws?token=&since=&client_id=` | `?token=<token>` | Hibernatable WebSocket 实时通道（`ping`/`pull`/`push`） |
| `PUT` | `/v1/spaces/:spaceId/media/:mediaKey` | `Bearer <token>` | 上传加密媒体（上限 15 MB） |
| `GET` | `/v1/spaces/:spaceId/media/:mediaKey` | `Bearer <token>` | 下载加密媒体 |
| `DELETE` | `/v1/spaces/:spaceId/media/:mediaKey` | `Bearer <token>` | 删除加密媒体 |
| `GET` | `/v1/spaces/:spaceId/info` | `Bearer <token>` | 查询空间统计信息 |

## 安全提示

- `POST /v1/spaces` 内置了单实例内存级 IP 限流，但 Cloudflare Worker 多实例相互独立。面向公网长期使用时，建议在 Cloudflare 控制台 **Security -> WAF -> Rate limiting rules** 中为 `POST /v1/spaces` 增加全局限流规则。
- 如需绑定自定义域名，在 Worker 控制台 **Settings -> Domains & Routes** 添加即可。

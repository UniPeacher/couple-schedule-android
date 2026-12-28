# 端到端加密同步协议规范 (`v1`)

本文档定义 Android 客户端与 `sync-server/`（Cloudflare Workers + Durable Objects + D1 + R2）之间的通信协议、鉴权模型、端到端加密格式与配对 URI 规范。

---

## 1. 安全模型与密钥派生

- **零知识中继**：服务器**永不接触**用户的明文日程、手账、周期记录、照片或 E2EE 主密钥。
- 每个情侣共享空间（Space）包含三项客户端秘密：
  1. `space_id`：16–64 位 URL-safe 字符（`[A-Za-z0-9_-]`），默认由客户端或服务器 CSPRNG 生成 24 字节随机值编码为 32 位 base64url。
  2. `auth_token`：随机生成的认证令牌（客户端本地保存于 `EncryptedSharedPreferences`）。服务器仅保存其 `SHA-256` 小写十六进制摘要（`token_hash`），校验时采用**常量时间比较**（constant-time XOR folding）。
  3. `e2ee_key`：256-bit（32 字节）AES-GCM 对称密钥，以 base64url 形式通过面对面二维码分享给伴侣，**绝不上传至服务器**。

---

## 2. 鉴权方式

除 `/health` 与 `POST /v1/spaces` 外，所有接口均需验证 `space_id` 对应的 `auth_token`：

- **HTTP 接口**：请求头携带
  ```http
  Authorization: Bearer <auth_token>
  ```
- **WebSocket 接口**（`GET /v1/spaces/:spaceId/ws`）：支持 `Authorization: Bearer <auth_token>` 请求头；受限于部分客户端 API，也允许通过查询参数 `?token=<auth_token>` 传递。

错误响应统一格式：

```json
{
  "ok": false,
  "error": "人类可读的错误描述",
  "code": "machine_readable_code"
}
```

常见状态码：`400`（参数格式错误）、`401`（鉴权失败）、`404`（空间或媒体不存在）、`409`（空间已存在）、`413`（请求体超限）、`426`（WebSocket 缺少 Upgrade 头）、`429`（创建空间触发限流）。

---

## 3. HTTP 与 WebSocket 接口

### 3.1 健康检查 `GET /health`

无需鉴权。

```json
{
  "ok": true,
  "service": "couple-schedule-sync",
  "version": "1.0.0"
}
```

### 3.2 创建空间 `POST /v1/spaces`

无需鉴权（按来源 IP 做窗口限流；建议生产环境叠加 Cloudflare WAF Rate Limiting 规则）。请求体上限 **16 KB**。

**请求体：**

```json
{
  "token_hash": "<64 位小写 hex SHA-256(auth_token)>",
  "space_id": "可选，16-64 位 [A-Za-z0-9_-]；留空由服务器随机生成"
}
```

**响应（`201 Created`）：**

```json
{
  "ok": true,
  "space_id": "k9F3_abc...",
  "created_at": 1735360000000
}
```

### 3.3 推送操作 `POST /v1/spaces/:spaceId/ops`

将本地变更批次提交到该空间对应的 Durable Object（`SpaceRoom`），由 DO 串行分配严格单调递增的 `seq`、原子写入 D1（按 `(space_id, op_id)` 幂等去重），并通过 WebSocket 广播给同空间其他在线客户端。

- 单批上限：`100` 条操作（`MAX_OPS_PER_BATCH`）
- 单条密文上限：解码后 `256 KB`（`MAX_CIPHERTEXT_BYTES`）
- 可选请求头 / 字段：`X-Client-Id` 或 `client_id`（用于广播时跳过发送方自身）

**请求体：**

```json
{
  "client_id": "550e8400-e29b-41d4-a716-446655440000",
  "ops": [
    {
      "op_id": "op_01J...",
      "table_name": "events",
      "record_id": "evt_123",
      "updated_at": 1735360123456,
      "deleted": false,
      "nonce": "<base64url 12 字节 IV>",
      "ciphertext": "<base64url AES-256-GCM 密文 || 16 字节 AuthTag>"
    }
  ]
}
```

**响应（`200 OK`）：**

```json
{
  "ok": true,
  "last_seq": 42,
  "acks": [
    { "op_id": "op_01J...", "seq": 42, "duplicate": false }
  ]
}
```

### 3.4 增量拉取 `GET /v1/spaces/:spaceId/ops?since=0&limit=200`

- `since`：非负整数，返回 `seq > since` 的操作（默认 `0`）。
- `limit`：正整数，默认 `200`，最大 `500`。

**响应（`200 OK`）：**

```json
{
  "ok": true,
  "space_id": "k9F3_abc...",
  "ops": [
    {
      "seq": 42,
      "op_id": "op_01J...",
      "table_name": "events",
      "record_id": "evt_123",
      "updated_at": 1735360123456,
      "deleted": false,
      "nonce": "...",
      "ciphertext": "...",
      "created_at": 1735360123789
    }
  ],
  "last_seq": 42,
  "has_more": false
}
```

### 3.5 实时通道 `GET /v1/spaces/:spaceId/ws`

升级为 WebSocket（由 Durable Object WebSocket Hibernation API 托管）。

**可选查询参数：**
- `token`：若无法设置 `Authorization` 头，可通过 query 传入 `auth_token`
- `client_id`：标识本设备，避免收到自己刚推送的广播
- `since`：若提供，连接建立后服务端立即下发 `seq > since` 的缺失操作（最多 200 条）

**客户端 → 服务端帧：**

```json
{ "type": "ping" }
{ "type": "pull", "since": 42, "limit": 200 }
{ "type": "push", "client_id": "...", "ops": [ /* 同 HTTP POST /ops */ ] }
```

**服务端 → 客户端帧：**

```json
{ "type": "pong", "ts": 1735360200000 }
{ "type": "ops", "space_id": "...", "ops": [ /* WireSyncOp[] */ ], "last_seq": 43, "has_more": false }
{ "type": "ack", "last_seq": 43, "acks": [ { "op_id": "...", "seq": 43, "duplicate": false } ] }
{ "type": "error", "code": "...", "error": "..." }
```

### 3.6 加密媒体对象 `/v1/spaces/:spaceId/media/:key`

`key` 仅允许 `[a-zA-Z0-9._-]{1,128}`（禁止 `.` 与 `..`），在 R2 内隔离存储为 `<spaceId>/<key>`。

| 方法 | 说明 |
| --- | --- |
| `PUT` | 上传已加密的二进制媒体流（上限 **15 MB**），`Content-Type: application/octet-stream`。返回 `{ ok: true, media_key, size }`。 |
| `GET` | 下载密文流，`Cache-Control: private, max-age=31536000, immutable`。客户端解密后写入本地 `filesDir/photos/`。 |
| `DELETE` | 删除指定加密媒体对象。返回 `{ ok: true }`。 |

### 3.7 空间统计 `GET /v1/spaces/:spaceId/info`

返回该空间的操作计数与媒体占用概览：

```json
{
  "ok": true,
  "space_id": "k9F3_abc...",
  "last_seq": 42,
  "op_count": 42,
  "media_count": 12,
  "media_bytes": 1843200,
  "created_at": 1735360000000
}
```

---

## 4. `SyncOp` 信封字段说明

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `seq` | `integer` | 服务端由 Durable Object 严格递增分配（客户端上行不包含） |
| `op_id` | `string` | 客户端生成的全局唯一操作 ID（最长 128 字符），用于幂等去重 |
| `table_name` | `string` | 逻辑表名（如 `events`, `comments`, `diaries`, `wishes`, `trips`, `anniversaries`, `cycle2`, `settings`） |
| `record_id` | `string` | 逻辑记录唯一 ID（最长 128 字符），配合 `updated_at` 执行 Last-Write-Wins (LWW) 合并 |
| `updated_at` | `integer` | 毫秒级 Unix 时间戳（非负整数） |
| `deleted` | `boolean` | 软删除墓碑标记 |
| `nonce` | `string` | 12 字节随机 IV 的 base64url 编码 |
| `ciphertext` | `string` | AES-256-GCM 加密后的 UTF-8 JSON 明文与 16 字节认证标签拼接，经 base64url 编码 |
| `created_at` | `integer` | 服务端入库时间戳（毫秒，仅下行返回） |

> 隐私说明：若用户在设置中关闭「同步周期记录」，客户端会跳过 `cycle` / `cycle2` 表的所有同步操作，相关数据仅保留在本地 SQLite 中。

---

## 5. AES-256-GCM 二进制格式

客户端所有加密统一使用 **AES-256-GCM**（密钥 256-bit / 32 字节，随机 IV 96-bit / 12 字节，认证标签 128-bit / 16 字节）：

- **结构化同步操作（`SyncOp`）**：IV 与密文分离存放：
  - `nonce = base64url(iv[12])`
  - `ciphertext = base64url(ct[N] || tag[16])`
  - 其中明文为对应记录的 UTF-8 JSON。
- **加密媒体文件（上传至 R2）**：单文件二进制封装，便于流式存取：
  ```text
  [12 bytes IV] || [N bytes AES-GCM Ciphertext] || [16 bytes GCM Auth Tag]
  ```
  - 每次上传均使用 `SecureRandom` 生成全新的 12 字节 IV，严禁在同一密钥下复用 IV。
  - 解密时若认证标签校验失败（数据被篡改或密钥不匹配），客户端立即拒绝写入并提示错误。

---

## 6. 配对二维码 URI 格式

创建空间后，客户端生成供伴侣扫描的深链 URI：

```text
couplesched://pair?v=1&server=<url_encoded_base_url>&space=<space_id>&token=<auth_token>&key=<e2ee_key_b64url>&role=b
```

| 参数 | 必填 | 说明 |
| --- | --- | --- |
| `v` | 否 | 协议版本，当前为 `1` |
| `server` | 是 | 同步服务器基础 URL（不含尾斜杠），如 `https://your-worker.workers.dev` |
| `space` | 是 | `space_id`（16–64 位 URL-safe 字符串） |
| `token` | 是 | 原始 `auth_token`（扫码方本地保存于安全存储，不通过网络发送给第三方） |
| `key` | 是 | 32 字节 AES-256 主密钥的 base64url 字符串 |
| `role` | 否 | 扫码方的默认身份角色（创建者为 `a`，被邀请者默认为 `b`） |

> 安全提示：该二维码包含完整的空间访问权与解密密钥，仅应通过面对面扫码或可信端到端加密通道分享给伴侣，切勿公开截图传播。

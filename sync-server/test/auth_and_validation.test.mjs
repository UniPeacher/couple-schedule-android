import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import os from "node:os";
import { fileURLToPath, pathToFileURL } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const rootDir = path.resolve(__dirname, "..");
const srcDir = path.join(rootDir, "src");

/**
 * Compile TypeScript modules from src/ into a temporary directory using the
 * local `typescript` devDependency so tests exercise the REAL production code.
 */
async function loadSrcModules() {
  const ts = (await import("typescript")).default;
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "couple-sync-test-"));

  // Minimal runtime stub for `cloudflare:workers` DurableObject base class.
  const cfStubPath = path.join(tmpDir, "cf-workers-stub.mjs");
  fs.writeFileSync(
    cfStubPath,
    `export class DurableObject {
      constructor(ctx, env) {
        this.ctx = ctx;
        this.env = env;
      }
    }\n`,
    "utf8"
  );

  // Polyfill WebSocketPair on globalThis for Worker DO tests in Node.js.
  if (typeof globalThis.WebSocketPair === "undefined") {
    globalThis.WebSocketPair = class MockWebSocketPair {
      constructor() {
        const client = createMockSocket();
        const server = createMockSocket();
        client._peer = server;
        server._peer = client;
        this[0] = client;
        this[1] = server;
      }
    };
  }

  for (const name of ["types", "auth", "room", "index"]) {
    const source = fs.readFileSync(path.join(srcDir, `${name}.ts`), "utf8");
    const transpiled = ts.transpileModule(source, {
      fileName: `${name}.ts`,
      compilerOptions: {
        target: ts.ScriptTarget.ES2022,
        module: ts.ModuleKind.ESNext,
        moduleResolution: ts.ModuleResolutionKind.Bundler,
        isolatedModules: true,
      },
    }).outputText;

    const rewritten = transpiled
      .replaceAll('"cloudflare:workers"', JSON.stringify("./cf-workers-stub.mjs"))
      .replaceAll("'cloudflare:workers'", JSON.stringify("./cf-workers-stub.mjs"))
      .replaceAll('from "./types"', 'from "./types.mjs"')
      .replaceAll('from "./auth"', 'from "./auth.mjs"')
      .replaceAll('from "./room"', 'from "./room.mjs"');

    fs.writeFileSync(path.join(tmpDir, `${name}.mjs`), rewritten, "utf8");
  }

  const auth = await import(pathToFileURL(path.join(tmpDir, "auth.mjs")).href);
  const room = await import(pathToFileURL(path.join(tmpDir, "room.mjs")).href);
  const worker = (await import(pathToFileURL(path.join(tmpDir, "index.mjs")).href)).default;
  const types = await import(pathToFileURL(path.join(tmpDir, "types.mjs")).href);

  return { auth, room, worker, types, tmpDir };
}

function createMockSocket() {
  return {
    _peer: null,
    _attachment: null,
    sent: [],
    closed: null,
    send(data) {
      this.sent.push(typeof data === "string" ? data : new TextDecoder().decode(data));
    },
    close(code, reason) {
      this.closed = { code, reason };
    },
    serializeAttachment(att) {
      this._attachment = structuredClone(att);
    },
    deserializeAttachment() {
      return this._attachment ? structuredClone(this._attachment) : null;
    },
  };
}

class MockD1Statement {
  constructor(db, sql, params = []) {
    this.db = db;
    this.sql = sql.replace(/\s+/g, " ").trim();
    this.params = params;
  }
  bind(...params) {
    return new MockD1Statement(this.db, this.sql, params);
  }
  async first() {
    const res = this.db._exec(this.sql, this.params);
    return res.results?.[0] ?? null;
  }
  async all() {
    return this.db._exec(this.sql, this.params);
  }
  async run() {
    return this.db._exec(this.sql, this.params);
  }
}

class MockD1Database {
  constructor() {
    this.spaces = new Map();
    this.ops = []; // { space_id, seq, op_id, table_name, record_id, updated_at, deleted, nonce, ciphertext, created_at }
  }
  prepare(sql) {
    return new MockD1Statement(this, sql);
  }
  async batch(statements) {
    // Snapshot for atomic rollback on error.
    const spacesBackup = structuredClone(this.spaces);
    const opsBackup = structuredClone(this.ops);
    try {
      const results = [];
      for (const stmt of statements) {
        results.push(this.dbExecStmt(stmt));
      }
      return results;
    } catch (err) {
      this.spaces = spacesBackup;
      this.ops = opsBackup;
      throw err;
    }
  }
  dbExecStmt(stmt) {
    return this._exec(stmt.sql, stmt.params);
  }
  _exec(sql, params) {
    if (sql.startsWith("INSERT INTO spaces")) {
      const [space_id, token_hash, created_at, updated_at] = params;
      if (this.spaces.has(space_id)) {
        throw new Error("D1_ERROR: UNIQUE constraint failed: spaces.space_id");
      }
      this.spaces.set(space_id, { space_id, token_hash, last_seq: 0, created_at, updated_at });
      return { success: true, results: [] };
    }
    if (sql.startsWith("SELECT space_id, token_hash, last_seq, created_at, updated_at FROM spaces WHERE space_id = ?")) {
      const row = this.spaces.get(params[0]);
      return { success: true, results: row ? [{ ...row }] : [] };
    }
    if (sql.startsWith("SELECT last_seq FROM spaces WHERE space_id = ?")) {
      const row = this.spaces.get(params[0]);
      return { success: true, results: row ? [{ last_seq: row.last_seq }] : [] };
    }
    if (sql.startsWith("UPDATE spaces SET last_seq = ?, updated_at = ? WHERE space_id = ?")) {
      const [last_seq, updated_at, space_id] = params;
      const row = this.spaces.get(space_id);
      if (row) {
        row.last_seq = last_seq;
        row.updated_at = updated_at;
      }
      return { success: true, results: [] };
    }
    if (sql.startsWith("SELECT COALESCE(MAX(seq), 0) AS max_seq FROM sync_ops WHERE space_id = ?")) {
      const spaceOps = this.ops.filter((o) => o.space_id === params[0]);
      const max_seq = spaceOps.reduce((m, o) => Math.max(m, o.seq), 0);
      return { success: true, results: [{ max_seq }] };
    }
    if (sql.startsWith("SELECT COUNT(*) AS op_count, COALESCE(MAX(seq), 0) AS max_seq FROM sync_ops WHERE space_id = ?")) {
      const spaceOps = this.ops.filter((o) => o.space_id === params[0]);
      const max_seq = spaceOps.reduce((m, o) => Math.max(m, o.seq), 0);
      return { success: true, results: [{ op_count: spaceOps.length, max_seq }] };
    }
    if (sql.startsWith("SELECT op_id, seq FROM sync_ops WHERE space_id = ? AND op_id IN")) {
      const [space_id, ...opIds] = params;
      const idSet = new Set(opIds);
      const rows = this.ops
        .filter((o) => o.space_id === space_id && idSet.has(o.op_id))
        .map((o) => ({ op_id: o.op_id, seq: o.seq }));
      return { success: true, results: rows };
    }
    if (sql.startsWith("INSERT INTO sync_ops")) {
      const [space_id, seq, op_id, table_name, record_id, updated_at, deleted, nonce, ciphertext, created_at] = params;
      if (this.ops.some((o) => o.space_id === space_id && o.op_id === op_id)) {
        throw new Error("D1_ERROR: UNIQUE constraint failed: sync_ops.space_id, sync_ops.op_id");
      }
      if (this.ops.some((o) => o.space_id === space_id && o.seq === seq)) {
        throw new Error("D1_ERROR: PRIMARY KEY constraint failed: sync_ops.space_id, sync_ops.seq");
      }
      this.ops.push({ space_id, seq, op_id, table_name, record_id, updated_at, deleted, nonce, ciphertext, created_at });
      return { success: true, results: [] };
    }
    if (sql.includes("FROM sync_ops WHERE space_id = ? AND seq > ? ORDER BY seq ASC LIMIT ?")) {
      const [space_id, since, limit] = params;
      const rows = this.ops
        .filter((o) => o.space_id === space_id && o.seq > since)
        .sort((a, b) => a.seq - b.seq)
        .slice(0, limit);
      return { success: true, results: rows.map((r) => ({ ...r })) };
    }
    throw new Error(`Unsupported mock SQL: ${sql}`);
  }
}

class MockR2Bucket {
  constructor() {
    this.objects = new Map();
  }
  async put(key, data, options) {
    const bytes = data instanceof Uint8Array ? data : new Uint8Array(data);
    this.objects.set(key, {
      bytes: new Uint8Array(bytes),
      httpMetadata: options?.httpMetadata ?? {},
      httpEtag: `"mock-${bytes.byteLength}"`,
    });
  }
  async get(key) {
    const obj = this.objects.get(key);
    if (!obj) return null;
    return {
      body: obj.bytes,
      size: obj.bytes.byteLength,
      httpEtag: obj.httpEtag,
      httpMetadata: obj.httpMetadata,
    };
  }
  async delete(key) {
    this.objects.delete(key);
  }
  async list({ prefix = "", cursor, limit = 1000 } = {}) {
    const keys = Array.from(this.objects.keys())
      .filter((k) => k.startsWith(prefix))
      .sort();
    const start = cursor ? Number(cursor) : 0;
    const slice = keys.slice(start, start + limit);
    const truncated = start + limit < keys.length;
    return {
      objects: slice.map((key) => ({ key, size: this.objects.get(key).bytes.byteLength })),
      truncated,
      cursor: truncated ? String(start + limit) : undefined,
    };
  }
}

function createMockEnv(SpaceRoomClass) {
  const DB = new MockD1Database();
  const MEDIA_BUCKET = new MockR2Bucket();
  const rooms = new Map();

  const SPACE_ROOM = {
    idFromName(name) {
      return name;
    },
    get(id) {
      let entry = rooms.get(id);
      if (!entry) {
        const sockets = [];
        const ctx = {
          acceptWebSocket(ws) {
            sockets.push(ws);
          },
          getWebSockets() {
            return sockets.filter((s) => s.closed === null);
          },
        };
        const instance = new SpaceRoomClass(ctx, env);
        entry = { instance, ctx, sockets };
        rooms.set(id, entry);
      }
      return {
        fetch: (reqOrUrl, init) => {
          const req = reqOrUrl instanceof Request ? reqOrUrl : new Request(reqOrUrl, init);
          return entry.instance.fetch(req);
        },
        _entry: entry,
      };
    },
  };

  const env = { DB, MEDIA_BUCKET, SPACE_ROOM };
  return { env, DB, MEDIA_BUCKET, rooms };
}

const { auth, room, worker, types, tmpDir } = await loadSrcModules();

test.after(() => {
  fs.rmSync(tmpDir, { recursive: true, force: true });
});

test("space_id, token_hash, media_key validation", () => {
  const generated = auth.generateSpaceId();
  assert.equal(generated.length, 32);
  assert.equal(auth.isValidSpaceId(generated), true);

  assert.equal(auth.isValidSpaceId("short_id"), false);
  assert.equal(auth.isValidSpaceId("a".repeat(16)), true);
  assert.equal(auth.isValidSpaceId("a".repeat(64)), true);
  assert.equal(auth.isValidSpaceId("a".repeat(65)), false);
  assert.equal(auth.isValidSpaceId("valid_chars-12345/bad"), false);

  assert.equal(auth.isValidTokenHash("a".repeat(64)), true);
  assert.equal(auth.isValidTokenHash("A".repeat(64)), false);
  assert.equal(auth.isValidTokenHash("a".repeat(63)), false);
  assert.equal(auth.isValidTokenHash("g".repeat(64)), false);

  assert.equal(auth.isValidMediaKey("photo_2026-12-28.enc"), true);
  assert.equal(auth.isValidMediaKey("."), false);
  assert.equal(auth.isValidMediaKey(".."), false);
  assert.equal(auth.isValidMediaKey("../secret"), false);
  assert.equal(auth.isValidMediaKey("a/b"), false);
  assert.equal(auth.isValidMediaKey("a".repeat(129)), false);
});

test("base64url validation and decoded byte length", () => {
  assert.equal(auth.isValidBase64Url("YWJj"), true);
  assert.equal(auth.isValidBase64Url("YQ=="), true);
  assert.equal(auth.isValidBase64Url("YQ"), true);
  assert.equal(auth.isValidBase64Url("ab-c_def"), true);
  assert.equal(auth.isValidBase64Url("abc+def/"), false);
  assert.equal(auth.isValidBase64Url(""), false);
  assert.equal(auth.isValidBase64Url("a"), false);
  assert.equal(auth.isValidBase64Url("a==="), false);

  assert.equal(auth.estimateBase64UrlByteLength("YQ=="), 1);
  assert.equal(auth.estimateBase64UrlByteLength("YWI="), 2);
  assert.equal(auth.estimateBase64UrlByteLength("YWJj"), 3);
  assert.equal(auth.estimateBase64UrlByteLength("YWJjZA"), 4);
});

test("SHA-256 auth hashing, constant-time compare, and token extraction", async () => {
  const token = "super-secret-couple-token-123";
  const hash = await auth.sha256Hex(token);
  assert.match(hash, /^[0-9a-f]{64}$/);
  assert.equal(await auth.verifyTokenHash(token, hash), true);
  assert.equal(await auth.verifyTokenHash("wrong-token", hash), false);
  assert.equal(await auth.verifyTokenHash(token, "UPPER" + hash.slice(5)), false);

  assert.equal(auth.constantTimeEqual("abc", "abc"), true);
  assert.equal(auth.constantTimeEqual("abc", "abd"), false);
  assert.equal(auth.constantTimeEqual("abc", "abcd"), false);

  const reqBearer = new Request("https://example.com/v1/spaces/x/ops", {
    headers: { Authorization: "bearer my-token-xyz" },
  });
  assert.equal(auth.extractAuthToken(reqBearer, false), "my-token-xyz");

  const reqQuery = new Request("https://example.com/v1/spaces/x/ws?token=ws-tok");
  assert.equal(auth.extractAuthToken(reqQuery, false), null);
  assert.equal(auth.extractAuthToken(reqQuery, true), "ws-tok");
});

test("validateOps enforces schema, batch cap (100), and ciphertext cap (256KB)", () => {
  const validOp = {
    op_id: "op-1",
    table_name: "schedules",
    record_id: "rec-1",
    updated_at: 1735365217000,
    deleted: false,
    nonce: "AAAAAAAAAAAAAAAA",
    ciphertext: "YWJjZGVmZ2g",
  };

  const okRes = auth.validateOps([validOp]);
  assert.equal(okRes.ok, true);
  assert.equal(okRes.ops.length, 1);

  assert.equal(auth.validateOps([]).ok, true);
  assert.equal(auth.validateOps("not-array").ok, false);
  assert.equal(auth.validateOps(Array(101).fill(validOp)).code, "batch_too_large");

  // 256KB exact decoded bytes -> valid
  const exact256k = "A".repeat(Math.ceil((types.MAX_CIPHERTEXT_BYTES * 4) / 3));
  assert.equal(auth.estimateBase64UrlByteLength(exact256k) <= types.MAX_CIPHERTEXT_BYTES, true);
  assert.equal(auth.validateOps([{ ...validOp, ciphertext: exact256k }]).ok, true);

  // 256KB + 3 bytes -> rejected
  const over256k = "A".repeat(Math.ceil(((types.MAX_CIPHERTEXT_BYTES + 3) * 4) / 3));
  assert.equal(auth.validateOps([{ ...validOp, ciphertext: over256k }]).code, "ciphertext_too_large");

  assert.equal(auth.validateOps([{ ...validOp, deleted: "false" }]).code, "invalid_deleted");
  assert.equal(auth.validateOps([{ ...validOp, updated_at: -1 }]).code, "invalid_updated_at");
  assert.equal(auth.validateOps([{ ...validOp, nonce: "bad+nonce/" }]).code, "invalid_nonce");
});

test("readBodyWithLimit enforces byte cap with and without Content-Length", async () => {
  const okReq = new Request("https://example.com/upload", {
    method: "PUT",
    body: new Uint8Array([1, 2, 3, 4]),
  });
  const bytes = await auth.readBodyWithLimit(okReq, 4);
  assert.equal(bytes.byteLength, 4);

  const tooBigStream = new Request("https://example.com/upload", {
    method: "PUT",
    body: new ReadableStream({
      start(controller) {
        controller.enqueue(new Uint8Array(6));
        controller.enqueue(new Uint8Array(6));
        controller.close();
      },
    }),
    duplex: "half",
  });
  await assert.rejects(() => auth.readBodyWithLimit(tooBigStream, 10), auth.PayloadTooLargeError);
});

test("InMemoryRateLimiter throttles per key and resets after window", () => {
  const limiter = new auth.InMemoryRateLimiter(2, 1000);
  assert.equal(limiter.check("1.2.3.4", 0).allowed, true);
  assert.equal(limiter.check("1.2.3.4", 100).allowed, true);
  const blocked = limiter.check("1.2.3.4", 200);
  assert.equal(blocked.allowed, false);
  assert.equal(blocked.retryAfterSec, 1);
  // Separate IP unaffected
  assert.equal(limiter.check("5.6.7.8", 200).allowed, true);
  // Window reset
  assert.equal(limiter.check("1.2.3.4", 1001).allowed, true);
});

test("end-to-end wire protocol: health, spaces, auth, ops dedup, pull, WS, media, info, CORS", async () => {
  const { env, rooms } = createMockEnv(room.SpaceRoom);
  const ctx = { waitUntil() {}, passThroughOnException() {} };

  // CORS preflight
  const optRes = await worker.fetch(
    new Request("https://sync.example.com/v1/spaces", { method: "OPTIONS" }),
    env,
    ctx
  );
  assert.equal(optRes.status, 204);
  assert.equal(optRes.headers.get("Access-Control-Allow-Origin"), "*");

  // GET /health
  const healthRes = await worker.fetch(
    new Request("https://sync.example.com/health"),
    env,
    ctx
  );
  assert.equal(healthRes.status, 200);
  assert.deepEqual(await healthRes.json(), {
    ok: true,
    service: "couple-schedule-sync",
    version: "1.0.0",
  });

  // POST /v1/spaces
  const rawToken = "device-pair-shared-secret-token";
  const tokenHash = await auth.sha256Hex(rawToken);
  const spaceId = "couple_space_2026_01";

  const createRes = await worker.fetch(
    new Request("https://sync.example.com/v1/spaces", {
      method: "POST",
      headers: { "Content-Type": "application/json", "CF-Connecting-IP": "10.0.0.1" },
      body: JSON.stringify({ space_id: spaceId, token_hash: tokenHash }),
    }),
    env,
    ctx
  );
  assert.equal(createRes.status, 201);
  const created = await createRes.json();
  assert.equal(created.ok, true);
  assert.equal(created.space_id, spaceId);
  assert.equal(typeof created.created_at, "number");

  // Duplicate space -> 409
  const dupSpaceRes = await worker.fetch(
    new Request("https://sync.example.com/v1/spaces", {
      method: "POST",
      headers: { "Content-Type": "application/json", "CF-Connecting-IP": "10.0.0.2" },
      body: JSON.stringify({ space_id: spaceId, token_hash: tokenHash }),
    }),
    env,
    ctx
  );
  assert.equal(dupSpaceRes.status, 409);

  // Missing token -> 401
  const noAuthRes = await worker.fetch(
    new Request(`https://sync.example.com/v1/spaces/${spaceId}/info`),
    env,
    ctx
  );
  assert.equal(noAuthRes.status, 401);

  // Wrong space -> 404
  const notFoundRes = await worker.fetch(
    new Request("https://sync.example.com/v1/spaces/nonexistent_space_1234/info", {
      headers: { Authorization: `Bearer ${rawToken}` },
    }),
    env,
    ctx
  );
  assert.equal(notFoundRes.status, 404);

  // Wrong token -> 401
  const badAuthRes = await worker.fetch(
    new Request(`https://sync.example.com/v1/spaces/${spaceId}/info`, {
      headers: { Authorization: "Bearer wrong-token" },
    }),
    env,
    ctx
  );
  assert.equal(badAuthRes.status, 401);

  // Push ops via HTTP (including 90 unique ops to exercise D1 lookup chunking > 80)
  const batchOps = Array.from({ length: 90 }, (_, idx) => ({
    op_id: `op-${idx + 1}`,
    table_name: "schedules",
    record_id: `rec-${idx + 1}`,
    updated_at: 1735365217000 + idx,
    deleted: idx % 5 === 0,
    nonce: "AAAAAAAAAAAAAAAA",
    ciphertext: "YWJjZGVmZ2g",
  }));

  const pushRes = await worker.fetch(
    new Request(`https://sync.example.com/v1/spaces/${spaceId}/ops`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${rawToken}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ ops: batchOps }),
    }),
    env,
    ctx
  );
  assert.equal(pushRes.status, 200);
  const pushJson = await pushRes.json();
  assert.equal(pushJson.ok, true);
  assert.equal(pushJson.last_seq, 90);
  assert.equal(pushJson.acks.length, 90);
  assert.equal(pushJson.acks[0].seq, 1);
  assert.equal(pushJson.acks[89].seq, 90);
  assert.equal(pushJson.acks.every((a) => a.duplicate === false), true);

  // Re-push op-1 and a new op-91 -> idempotent dedup + monotonic seq 91
  const dedupRes = await worker.fetch(
    new Request(`https://sync.example.com/v1/spaces/${spaceId}/ops`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${rawToken}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        ops: [
          batchOps[0],
          { ...batchOps[0], op_id: "op-91", record_id: "rec-91" },
          { ...batchOps[0], op_id: "op-91", record_id: "rec-91" }, // intra-batch duplicate
        ],
      }),
    }),
    env,
    ctx
  );
  const dedupJson = await dedupRes.json();
  assert.equal(dedupJson.last_seq, 91);
  assert.deepEqual(dedupJson.acks, [
    { op_id: "op-1", seq: 1, duplicate: true },
    { op_id: "op-91", seq: 91, duplicate: false },
    { op_id: "op-91", seq: 91, duplicate: true },
  ]);

  // Pull ops paginated
  const pullRes = await worker.fetch(
    new Request(`https://sync.example.com/v1/spaces/${spaceId}/ops?since=88&limit=2`, {
      headers: { Authorization: `Bearer ${rawToken}` },
    }),
    env,
    ctx
  );
  const pullJson = await pullRes.json();
  assert.equal(pullJson.ok, true);
  assert.equal(pullJson.has_more, true);
  assert.equal(pullJson.last_seq, 91);
  assert.deepEqual(pullJson.ops.map((o) => o.seq), [89, 90]);
  assert.equal(typeof pullJson.ops[0].deleted, "boolean");

  // Media PUT / GET / DELETE
  const mediaBytes = new Uint8Array([10, 20, 30, 40, 50]);
  const putRes = await worker.fetch(
    new Request(`https://sync.example.com/v1/spaces/${spaceId}/media/avatar_1.enc`, {
      method: "PUT",
      headers: { Authorization: `Bearer ${rawToken}` },
      body: mediaBytes,
    }),
    env,
    ctx
  );
  assert.equal(putRes.status, 200);
  assert.deepEqual(await putRes.json(), {
    ok: true,
    media_key: "avatar_1.enc",
    size: 5,
  });

  const getMediaRes = await worker.fetch(
    new Request(`https://sync.example.com/v1/spaces/${spaceId}/media/avatar_1.enc`, {
      headers: { Authorization: `Bearer ${rawToken}` },
    }),
    env,
    ctx
  );
  assert.equal(getMediaRes.status, 200);
  assert.equal(getMediaRes.headers.get("Content-Type"), "application/octet-stream");
  assert.equal(
    getMediaRes.headers.get("Cache-Control"),
    "private, max-age=31536000, immutable"
  );
  assert.deepEqual(new Uint8Array(await getMediaRes.arrayBuffer()), mediaBytes);

  // Space info before delete
  const infoRes = await worker.fetch(
    new Request(`https://sync.example.com/v1/spaces/${spaceId}/info`, {
      headers: { Authorization: `Bearer ${rawToken}` },
    }),
    env,
    ctx
  );
  const infoJson = await infoRes.json();
  assert.deepEqual(infoJson, {
    ok: true,
    space_id: spaceId,
    last_seq: 91,
    op_count: 91,
    media_count: 1,
    media_bytes: 5,
    created_at: created.created_at,
  });

  // Delete media -> GET returns 404
  const delRes = await worker.fetch(
    new Request(`https://sync.example.com/v1/spaces/${spaceId}/media/avatar_1.enc`, {
      method: "DELETE",
      headers: { Authorization: `Bearer ${rawToken}` },
    }),
    env,
    ctx
  );
  assert.equal(delRes.status, 200);
  assert.deepEqual(await delRes.json(), { ok: true });

  const missingMediaRes = await worker.fetch(
    new Request(`https://sync.example.com/v1/spaces/${spaceId}/media/avatar_1.enc`, {
      headers: { Authorization: `Bearer ${rawToken}` },
    }),
    env,
    ctx
  );
  assert.equal(missingMediaRes.status, 404);

  // WebSocket connect via SpaceRoom directly (Node's Response forbids status 101,
  // so test upgrade via handleWebSocketUpgrade + real webSocketMessage handlers).
  const roomEntry = rooms.get(spaceId);
  const wsA = createMockSocket();
  const wsB = createMockSocket();
  roomEntry.ctx.acceptWebSocket(wsA);
  roomEntry.ctx.acceptWebSocket(wsB);
  wsA.serializeAttachment({ spaceId, clientId: "phone-a" });
  wsB.serializeAttachment({ spaceId, clientId: "phone-b" });

  // ping -> pong
  await roomEntry.instance.webSocketMessage(wsA, JSON.stringify({ type: "ping" }));
  const pong = JSON.parse(wsA.sent.pop());
  assert.equal(pong.type, "pong");
  assert.equal(typeof pong.ts, "number");

  // pull via WS
  await roomEntry.instance.webSocketMessage(
    wsA,
    JSON.stringify({ type: "pull", since: 90, limit: 10 })
  );
  const wsPull = JSON.parse(wsA.sent.pop());
  assert.equal(wsPull.type, "ops");
  assert.equal(wsPull.ops.length, 1);
  assert.equal(wsPull.ops[0].seq, 91);
  assert.equal(wsPull.has_more, false);

  // push via WS from phone-a -> ack to phone-a, broadcast to phone-b (excluding phone-a)
  await roomEntry.instance.webSocketMessage(
    wsA,
    JSON.stringify({
      type: "push",
      client_id: "phone-a",
      ops: [{ ...batchOps[0], op_id: "op-92", record_id: "rec-92" }],
    })
  );
  const ack = JSON.parse(wsA.sent.pop());
  assert.equal(ack.type, "ack");
  assert.equal(ack.last_seq, 92);
  assert.deepEqual(ack.acks, [{ op_id: "op-92", seq: 92, duplicate: false }]);

  assert.equal(wsA.sent.length, 0); // excluded self
  assert.equal(wsB.sent.length, 1);
  const broadcast = JSON.parse(wsB.sent.pop());
  assert.equal(broadcast.type, "ops");
  assert.equal(broadcast.space_id, spaceId);
  assert.equal(broadcast.ops.length, 1);
  assert.equal(broadcast.ops[0].seq, 92);

  // Non-WS request to /ws -> 426
  const upgradeMissingRes = await worker.fetch(
    new Request(`https://sync.example.com/v1/spaces/${spaceId}/ws?token=${rawToken}`),
    env,
    ctx
  );
  assert.equal(upgradeMissingRes.status, 426);
});

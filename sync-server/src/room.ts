import { DurableObject } from "cloudflare:workers";
import {
  normalizeClientId,
  parseNonNegativeInt,
  parsePositiveIntInRange,
  validateOps,
} from "./auth";
import {
  DEFAULT_PULL_LIMIT,
  MAX_PULL_LIMIT,
  type Env,
  type IncomingOp,
  type OpAck,
  type PullOpsResult,
  type PushOpsResult,
  type SyncOpRow,
  type WireSyncOp,
  type WsAttachment,
  type WsIncomingMessage,
} from "./types";

const D1_LOOKUP_CHUNK_SIZE = 80; // Keep bound parameters well below D1's 100-param limit

function rowToWireOp(row: SyncOpRow): WireSyncOp {
  return {
    seq: Number(row.seq),
    op_id: row.op_id,
    table_name: row.table_name,
    record_id: row.record_id,
    updated_at: Number(row.updated_at),
    deleted: Boolean(row.deleted),
    nonce: row.nonce,
    ciphertext: row.ciphertext,
    created_at: Number(row.created_at),
  };
}

function isUniqueConstraintError(err: unknown): boolean {
  if (!(err instanceof Error)) return false;
  const msg = err.message.toLowerCase();
  return msg.includes("unique constraint") || msg.includes("primary key");
}

function toSafeCloseCode(code: number): number {
  if (code === 1000 || (code >= 3000 && code <= 4999)) {
    return code;
  }
  return 1000;
}

export class SpaceRoom extends DurableObject<Env> {
  private lastSeq: number | null = null;
  private loadedSpaceId: string | null = null;
  private writeQueue: Promise<void> = Promise.resolve();

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
  }

  /**
   * Serializes all seq-allocating writes inside this Durable Object so that
   * seq numbers are strictly monotonic even across async D1 I/O boundaries.
   */
  private enqueue<T>(task: () => Promise<T>): Promise<T> {
    const run = this.writeQueue.then(task, task);
    this.writeQueue = run.then(
      () => undefined,
      () => undefined
    );
    return run;
  }

  private async ensureLastSeqLoaded(spaceId: string): Promise<number> {
    if (this.loadedSpaceId === spaceId && this.lastSeq !== null) {
      return this.lastSeq;
    }

    const [spaceRow, maxRow] = await Promise.all([
      this.env.DB.prepare("SELECT last_seq FROM spaces WHERE space_id = ?")
        .bind(spaceId)
        .first<{ last_seq: number }>(),
      this.env.DB.prepare(
        "SELECT COALESCE(MAX(seq), 0) AS max_seq FROM sync_ops WHERE space_id = ?"
      )
        .bind(spaceId)
        .first<{ max_seq: number }>(),
    ]);

    const seqFromSpace = Number(spaceRow?.last_seq ?? 0);
    const seqFromOps = Number(maxRow?.max_seq ?? 0);
    const current = Math.max(seqFromSpace, seqFromOps);
    this.loadedSpaceId = spaceId;
    this.lastSeq = current;
    return current;
  }

  private async lookupExistingOps(
    spaceId: string,
    opIds: string[]
  ): Promise<Map<string, number>> {
    const existing = new Map<string, number>();
    const uniqueIds = Array.from(new Set(opIds));

    for (let i = 0; i < uniqueIds.length; i += D1_LOOKUP_CHUNK_SIZE) {
      const chunk = uniqueIds.slice(i, i + D1_LOOKUP_CHUNK_SIZE);
      const placeholders = chunk.map(() => "?").join(",");
      const stmt = this.env.DB.prepare(
        `SELECT op_id, seq FROM sync_ops WHERE space_id = ? AND op_id IN (${placeholders})`
      ).bind(spaceId, ...chunk);
      const result = await stmt.all<{ op_id: string; seq: number }>();
      for (const row of result.results ?? []) {
        existing.set(row.op_id, Number(row.seq));
      }
    }

    return existing;
  }

  private async persistAndBroadcastOpsOnce(
    spaceId: string,
    ops: IncomingOp[],
    excludeClientId: string | null
  ): Promise<PushOpsResult> {
    const currentSeq = await this.ensureLastSeqLoaded(spaceId);
    if (ops.length === 0) {
      return { last_seq: currentSeq, acks: [], inserted: [] };
    }

    const existingMap = await this.lookupExistingOps(
      spaceId,
      ops.map((o) => o.op_id)
    );

    let nextSeq = currentSeq;
    const now = Date.now();
    const acks: OpAck[] = [];
    const inserted: WireSyncOp[] = [];
    const statements: D1PreparedStatement[] = [];
    const seenInBatch = new Map<string, number>();

    for (const op of ops) {
      const dbSeq = existingMap.get(op.op_id);
      if (dbSeq !== undefined) {
        acks.push({ op_id: op.op_id, seq: dbSeq, duplicate: true });
        continue;
      }

      const batchSeq = seenInBatch.get(op.op_id);
      if (batchSeq !== undefined) {
        acks.push({ op_id: op.op_id, seq: batchSeq, duplicate: true });
        continue;
      }

      nextSeq += 1;
      seenInBatch.set(op.op_id, nextSeq);

      const wireOp: WireSyncOp = {
        seq: nextSeq,
        op_id: op.op_id,
        table_name: op.table_name,
        record_id: op.record_id,
        updated_at: op.updated_at,
        deleted: op.deleted,
        nonce: op.nonce,
        ciphertext: op.ciphertext,
        created_at: now,
      };
      inserted.push(wireOp);
      acks.push({ op_id: op.op_id, seq: nextSeq, duplicate: false });

      statements.push(
        this.env.DB.prepare(
          `INSERT INTO sync_ops
            (space_id, seq, op_id, table_name, record_id, updated_at, deleted, nonce, ciphertext, created_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
        ).bind(
          spaceId,
          wireOp.seq,
          wireOp.op_id,
          wireOp.table_name,
          wireOp.record_id,
          wireOp.updated_at,
          wireOp.deleted ? 1 : 0,
          wireOp.nonce,
          wireOp.ciphertext,
          wireOp.created_at
        )
      );
    }

    if (statements.length > 0) {
      statements.push(
        this.env.DB.prepare(
          "UPDATE spaces SET last_seq = ?, updated_at = ? WHERE space_id = ?"
        ).bind(nextSeq, now, spaceId)
      );
      await this.env.DB.batch(statements);
      this.lastSeq = nextSeq;
      this.broadcastOps(spaceId, inserted, nextSeq, excludeClientId);
    }

    return { last_seq: nextSeq, acks, inserted };
  }

  private async persistAndBroadcastOps(
    spaceId: string,
    ops: IncomingOp[],
    excludeClientId: string | null
  ): Promise<PushOpsResult> {
    return this.enqueue(async () => {
      try {
        return await this.persistAndBroadcastOpsOnce(spaceId, ops, excludeClientId);
      } catch (err) {
        if (isUniqueConstraintError(err)) {
          // Reload authoritative seq from D1 and retry once idempotently.
          this.loadedSpaceId = null;
          this.lastSeq = null;
          return this.persistAndBroadcastOpsOnce(spaceId, ops, excludeClientId);
        }
        throw err;
      }
    });
  }

  private async pullOps(
    spaceId: string,
    since: number,
    limit: number
  ): Promise<PullOpsResult> {
    const [opsResult, lastSeq] = await Promise.all([
      this.env.DB.prepare(
        `SELECT space_id, seq, op_id, table_name, record_id, updated_at, deleted, nonce, ciphertext, created_at
         FROM sync_ops
         WHERE space_id = ? AND seq > ?
         ORDER BY seq ASC
         LIMIT ?`
      )
        .bind(spaceId, since, limit + 1)
        .all<SyncOpRow>(),
      this.ensureLastSeqLoaded(spaceId),
    ]);

    const rows = opsResult.results ?? [];
    const hasMore = rows.length > limit;
    const pageRows = hasMore ? rows.slice(0, limit) : rows;
    const ops = pageRows.map(rowToWireOp);
    const maxPageSeq = ops.length > 0 ? ops[ops.length - 1].seq : 0;

    return {
      ops,
      last_seq: Math.max(lastSeq, maxPageSeq),
      has_more: hasMore,
    };
  }

  private broadcastOps(
    spaceId: string,
    ops: WireSyncOp[],
    lastSeq: number,
    excludeClientId: string | null
  ): void {
    if (ops.length === 0) return;

    const payload = JSON.stringify({
      type: "ops",
      space_id: spaceId,
      ops,
      last_seq: lastSeq,
    });

    for (const ws of this.ctx.getWebSockets()) {
      try {
        if (excludeClientId) {
          const attachment = ws.deserializeAttachment() as WsAttachment | null;
          if (attachment?.clientId && attachment.clientId === excludeClientId) {
            continue;
          }
        }
        ws.send(payload);
      } catch {
        // Ignore broken sockets; webSocketClose/webSocketError cleans them up.
      }
    }
  }

  async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    const spaceId = request.headers.get("X-Space-Id");
    if (!spaceId) {
      return Response.json(
        { ok: false, error: "Missing X-Space-Id header" },
        { status: 400 }
      );
    }

    if (url.pathname.endsWith("/ops") && request.method === "POST") {
      try {
        const body = (await request.json()) as {
          ops: IncomingOp[];
          client_id?: string | null;
        };
        const excludeClientId = normalizeClientId(body.client_id);
        const result = await this.persistAndBroadcastOps(
          spaceId,
          body.ops,
          excludeClientId
        );
        return Response.json({
          ok: true,
          last_seq: result.last_seq,
          acks: result.acks,
        });
      } catch (err) {
        console.error("SpaceRoom POST /ops failed:", err);
        return Response.json(
          { ok: false, error: "Failed to persist ops" },
          { status: 500 }
        );
      }
    }

    if (
      url.pathname.endsWith("/ws") &&
      request.headers.get("Upgrade")?.toLowerCase() === "websocket"
    ) {
      return this.handleWebSocketUpgrade(url, spaceId);
    }

    return Response.json({ ok: false, error: "Not found" }, { status: 404 });
  }

  private async handleWebSocketUpgrade(
    url: URL,
    spaceId: string
  ): Promise<Response> {
    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];

    const clientId = normalizeClientId(url.searchParams.get("client_id"));
    const attachment: WsAttachment = { spaceId, clientId };

    this.ctx.acceptWebSocket(server);
    server.serializeAttachment(attachment);

    const sinceRaw = url.searchParams.get("since");
    if (sinceRaw !== null && sinceRaw !== "") {
      const since = parseNonNegativeInt(sinceRaw, 0);
      if (since !== null) {
        try {
          const missed = await this.pullOps(spaceId, since, DEFAULT_PULL_LIMIT);
          server.send(
            JSON.stringify({
              type: "ops",
              space_id: spaceId,
              ops: missed.ops,
              last_seq: missed.last_seq,
              has_more: missed.has_more,
            })
          );
        } catch (err) {
          console.error("SpaceRoom initial WS pull failed:", err);
          server.send(
            JSON.stringify({
              type: "error",
              code: "initial_pull_failed",
              error: "Failed to load missed operations",
            })
          );
        }
      }
    }

    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(
    ws: WebSocket,
    message: string | ArrayBuffer
  ): Promise<void> {
    const attachment = ws.deserializeAttachment() as WsAttachment | null;
    if (!attachment?.spaceId) {
      this.safeSend(ws, {
        type: "error",
        code: "missing_space_context",
        error: "WebSocket session is missing space context",
      });
      return;
    }

    let rawText: string;
    if (typeof message === "string") {
      rawText = message;
    } else {
      rawText = new TextDecoder().decode(message);
    }

    let parsed: WsIncomingMessage;
    try {
      const json = JSON.parse(rawText);
      if (typeof json !== "object" || json === null || Array.isArray(json)) {
        throw new Error("Frame must be a JSON object");
      }
      parsed = json as WsIncomingMessage;
    } catch {
      this.safeSend(ws, {
        type: "error",
        code: "invalid_json",
        error: "Invalid JSON message frame",
      });
      return;
    }

    const spaceId = attachment.spaceId;

    if (parsed.type === "ping") {
      this.safeSend(ws, { type: "pong", ts: Date.now() });
      return;
    }

    if (parsed.type === "pull") {
      const since =
        parsed.since === undefined
          ? 0
          : parseNonNegativeInt(String(parsed.since), 0);
      const limit =
        parsed.limit === undefined
          ? DEFAULT_PULL_LIMIT
          : parsePositiveIntInRange(
              String(parsed.limit),
              DEFAULT_PULL_LIMIT,
              1,
              MAX_PULL_LIMIT
            );

      if (since === null || limit === null) {
        this.safeSend(ws, {
          type: "error",
          code: "invalid_pull_params",
          error: "'since' must be >= 0 and 'limit' must be a positive integer",
        });
        return;
      }

      try {
        const result = await this.pullOps(spaceId, since, limit);
        this.safeSend(ws, {
          type: "ops",
          space_id: spaceId,
          ops: result.ops,
          last_seq: result.last_seq,
          has_more: result.has_more,
        });
      } catch (err) {
        console.error("SpaceRoom WS pull failed:", err);
        this.safeSend(ws, {
          type: "error",
          code: "pull_failed",
          error: "Failed to pull operations",
        });
      }
      return;
    }

    if (parsed.type === "push") {
      const validation = validateOps(parsed.ops);
      if (!validation.ok) {
        this.safeSend(ws, {
          type: "error",
          code: validation.code,
          error: validation.error,
        });
        return;
      }

      const excludeClientId =
        normalizeClientId(parsed.client_id) ?? attachment.clientId;

      try {
        const result = await this.persistAndBroadcastOps(
          spaceId,
          validation.ops,
          excludeClientId
        );
        this.safeSend(ws, {
          type: "ack",
          last_seq: result.last_seq,
          acks: result.acks,
        });
      } catch (err) {
        console.error("SpaceRoom WS push failed:", err);
        this.safeSend(ws, {
          type: "error",
          code: "push_failed",
          error: "Failed to persist operations",
        });
      }
      return;
    }

    this.safeSend(ws, {
      type: "error",
      code: "unknown_message_type",
      error: "Supported message types: ping, pull, push",
    });
  }

  async webSocketClose(
    ws: WebSocket,
    code: number,
    reason: string,
    _wasClean: boolean
  ): Promise<void> {
    try {
      ws.close(toSafeCloseCode(code), reason);
    } catch {
      // Socket may already be closed.
    }
  }

  async webSocketError(ws: WebSocket, error: unknown): Promise<void> {
    console.error("SpaceRoom WebSocket error:", error);
    try {
      ws.close(1011, "WebSocket error");
    } catch {
      // Socket may already be closed.
    }
  }

  private safeSend(ws: WebSocket, data: unknown): void {
    try {
      ws.send(JSON.stringify(data));
    } catch {
      // Ignore send failure on closing/broken sockets.
    }
  }
}

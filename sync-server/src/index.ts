import {
  InMemoryRateLimiter,
  PayloadTooLargeError,
  extractAuthToken,
  generateSpaceId,
  getClientIp,
  isValidMediaKey,
  isValidSpaceId,
  isValidTokenHash,
  normalizeClientId,
  parseNonNegativeInt,
  parsePositiveIntInRange,
  readBodyWithLimit,
  validateOps,
  verifyTokenHash,
} from "./auth";
import { SpaceRoom } from "./room";
import {
  DEFAULT_PULL_LIMIT,
  MAX_MEDIA_BYTES,
  MAX_OPS_BODY_BYTES,
  MAX_PULL_LIMIT,
  MAX_SPACES_BODY_BYTES,
  SERVICE_NAME,
  SERVICE_VERSION,
  type Env,
  type SpaceRow,
  type SyncOpRow,
  type WireSyncOp,
} from "./types";

export { SpaceRoom };

const createSpaceLimiter = new InMemoryRateLimiter(20, 10 * 60 * 1000);

const CORS_HEADERS: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, PUT, DELETE, OPTIONS",
  "Access-Control-Allow-Headers": "Authorization, Content-Type, X-Client-Id",
  "Access-Control-Max-Age": "86400",
};

function jsonResponse(
  body: unknown,
  status = 200,
  extraHeaders?: Record<string, string>
): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...CORS_HEADERS,
      ...extraHeaders,
    },
  });
}

function errorResponse(
  status: number,
  error: string,
  code?: string,
  extraHeaders?: Record<string, string>
): Response {
  return jsonResponse(
    code ? { ok: false, error, code } : { ok: false, error },
    status,
    extraHeaders
  );
}

function isUniqueConstraintError(err: unknown): boolean {
  if (!(err instanceof Error)) return false;
  const msg = err.message.toLowerCase();
  return msg.includes("unique constraint") || msg.includes("primary key");
}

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

async function authenticateSpaceRequest(
  request: Request,
  env: Env,
  spaceId: string,
  allowQueryToken: boolean
): Promise<{ space: SpaceRow } | { response: Response }> {
  if (!isValidSpaceId(spaceId)) {
    return {
      response: errorResponse(400, "Invalid space_id format", "invalid_space_id"),
    };
  }

  const rawToken = extractAuthToken(request, allowQueryToken);
  if (!rawToken) {
    return {
      response: errorResponse(401, "Missing or invalid authorization token", "unauthorized"),
    };
  }

  const space = await env.DB.prepare(
    "SELECT space_id, token_hash, last_seq, created_at, updated_at FROM spaces WHERE space_id = ?"
  )
    .bind(spaceId)
    .first<SpaceRow>();

  if (!space) {
    return {
      response: errorResponse(404, "Space not found", "space_not_found"),
    };
  }

  const valid = await verifyTokenHash(rawToken, space.token_hash);
  if (!valid) {
    return {
      response: errorResponse(401, "Invalid authorization token", "unauthorized"),
    };
  }

  return { space };
}

async function handleCreateSpace(request: Request, env: Env): Promise<Response> {
  const clientIp = getClientIp(request);
  const rate = createSpaceLimiter.check(clientIp);
  if (!rate.allowed) {
    return errorResponse(
      429,
      "Too many space creation requests. Please retry later.",
      "rate_limited",
      { "Retry-After": String(rate.retryAfterSec) }
    );
  }

  let bodyText: string;
  try {
    const bytes = await readBodyWithLimit(request, MAX_SPACES_BODY_BYTES);
    bodyText = new TextDecoder().decode(bytes);
  } catch (err) {
    if (err instanceof PayloadTooLargeError) {
      return errorResponse(413, err.message, "payload_too_large");
    }
    throw err;
  }

  let payload: Record<string, unknown>;
  try {
    const parsed = JSON.parse(bodyText);
    if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
      return errorResponse(400, "Request body must be a JSON object", "invalid_json");
    }
    payload = parsed as Record<string, unknown>;
  } catch {
    return errorResponse(400, "Invalid JSON body", "invalid_json");
  }

  if (!isValidTokenHash(payload.token_hash)) {
    return errorResponse(
      400,
      "token_hash must be a 64-character lowercase hex SHA-256 string",
      "invalid_token_hash"
    );
  }

  let spaceId: string;
  if (payload.space_id === undefined || payload.space_id === null || payload.space_id === "") {
    spaceId = generateSpaceId();
  } else if (isValidSpaceId(payload.space_id)) {
    spaceId = payload.space_id;
  } else {
    return errorResponse(
      400,
      "space_id must be 16-64 URL-safe characters ([A-Za-z0-9_-])",
      "invalid_space_id"
    );
  }

  const now = Date.now();
  try {
    await env.DB.prepare(
      `INSERT INTO spaces (space_id, token_hash, last_seq, created_at, updated_at)
       VALUES (?, ?, 0, ?, ?)`
    )
      .bind(spaceId, payload.token_hash, now, now)
      .run();
  } catch (err) {
    if (isUniqueConstraintError(err)) {
      return errorResponse(409, "Space already exists", "space_already_exists");
    }
    console.error("Failed to create space:", err);
    return errorResponse(500, "Failed to create space", "internal_error");
  }

  return jsonResponse(
    {
      ok: true,
      space_id: spaceId,
      created_at: now,
    },
    201
  );
}

async function handlePushOps(
  request: Request,
  env: Env,
  spaceId: string
): Promise<Response> {
  const auth = await authenticateSpaceRequest(request, env, spaceId, false);
  if ("response" in auth) return auth.response;

  let bodyText: string;
  try {
    const bytes = await readBodyWithLimit(request, MAX_OPS_BODY_BYTES);
    bodyText = new TextDecoder().decode(bytes);
  } catch (err) {
    if (err instanceof PayloadTooLargeError) {
      return errorResponse(413, err.message, "payload_too_large");
    }
    throw err;
  }

  let payload: Record<string, unknown>;
  try {
    const parsed = JSON.parse(bodyText);
    if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
      return errorResponse(400, "Request body must be a JSON object", "invalid_json");
    }
    payload = parsed as Record<string, unknown>;
  } catch {
    return errorResponse(400, "Invalid JSON body", "invalid_json");
  }

  const validation = validateOps(payload.ops);
  if (!validation.ok) {
    return errorResponse(400, validation.error, validation.code);
  }

  const clientId =
    normalizeClientId(payload.client_id) ??
    normalizeClientId(request.headers.get("X-Client-Id"));

  const stub = env.SPACE_ROOM.get(env.SPACE_ROOM.idFromName(spaceId));
  const roomResponse = await stub.fetch("https://space-room.internal/ops", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-Space-Id": spaceId,
    },
    body: JSON.stringify({
      ops: validation.ops,
      client_id: clientId,
    }),
  });

  const resultBody = await roomResponse.text();
  return new Response(resultBody, {
    status: roomResponse.status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...CORS_HEADERS,
    },
  });
}

async function handlePullOps(
  request: Request,
  env: Env,
  spaceId: string,
  url: URL
): Promise<Response> {
  const auth = await authenticateSpaceRequest(request, env, spaceId, false);
  if ("response" in auth) return auth.response;

  const since = parseNonNegativeInt(url.searchParams.get("since"), 0);
  if (since === null) {
    return errorResponse(400, "since must be a non-negative integer", "invalid_since");
  }

  const limit = parsePositiveIntInRange(
    url.searchParams.get("limit"),
    DEFAULT_PULL_LIMIT,
    1,
    MAX_PULL_LIMIT
  );
  if (limit === null) {
    return errorResponse(
      400,
      `limit must be an integer between 1 and ${MAX_PULL_LIMIT}`,
      "invalid_limit"
    );
  }

  const result = await env.DB.prepare(
    `SELECT space_id, seq, op_id, table_name, record_id, updated_at, deleted, nonce, ciphertext, created_at
     FROM sync_ops
     WHERE space_id = ? AND seq > ?
     ORDER BY seq ASC
     LIMIT ?`
  )
    .bind(spaceId, since, limit + 1)
    .all<SyncOpRow>();

  const rows = result.results ?? [];
  const hasMore = rows.length > limit;
  const pageRows = hasMore ? rows.slice(0, limit) : rows;
  const ops = pageRows.map(rowToWireOp);
  const maxPageSeq = ops.length > 0 ? ops[ops.length - 1].seq : 0;

  return jsonResponse({
    ok: true,
    space_id: spaceId,
    ops,
    last_seq: Math.max(Number(auth.space.last_seq), maxPageSeq),
    has_more: hasMore,
  });
}

async function handleWebSocket(
  request: Request,
  env: Env,
  spaceId: string,
  url: URL
): Promise<Response> {
  if (request.headers.get("Upgrade")?.toLowerCase() !== "websocket") {
    return errorResponse(426, "Expected Upgrade: websocket", "upgrade_required");
  }

  const auth = await authenticateSpaceRequest(request, env, spaceId, true);
  if ("response" in auth) return auth.response;

  const sinceParam = url.searchParams.get("since");
  if (sinceParam !== null && sinceParam !== "") {
    const parsedSince = parseNonNegativeInt(sinceParam, 0);
    if (parsedSince === null) {
      return errorResponse(400, "since must be a non-negative integer", "invalid_since");
    }
  }

  const forwardUrl = new URL("https://space-room.internal/ws");
  if (sinceParam !== null && sinceParam !== "") {
    forwardUrl.searchParams.set("since", sinceParam);
  }
  const clientId = normalizeClientId(url.searchParams.get("client_id"));
  if (clientId) {
    forwardUrl.searchParams.set("client_id", clientId);
  }

  const stub = env.SPACE_ROOM.get(env.SPACE_ROOM.idFromName(spaceId));
  return stub.fetch(forwardUrl.toString(), {
    method: "GET",
    headers: {
      Upgrade: "websocket",
      "X-Space-Id": spaceId,
    },
  });
}

async function handlePutMedia(
  request: Request,
  env: Env,
  spaceId: string,
  mediaKey: string
): Promise<Response> {
  const auth = await authenticateSpaceRequest(request, env, spaceId, false);
  if ("response" in auth) return auth.response;

  if (!isValidMediaKey(mediaKey)) {
    return errorResponse(400, "Invalid media key format", "invalid_media_key");
  }

  let bodyBytes: Uint8Array;
  try {
    bodyBytes = await readBodyWithLimit(request, MAX_MEDIA_BYTES);
  } catch (err) {
    if (err instanceof PayloadTooLargeError) {
      return errorResponse(413, err.message, "payload_too_large");
    }
    throw err;
  }

  const r2Key = `${spaceId}/${mediaKey}`;
  await env.MEDIA_BUCKET.put(r2Key, bodyBytes, {
    httpMetadata: {
      contentType: "application/octet-stream",
    },
  });

  return jsonResponse({
    ok: true,
    media_key: mediaKey,
    size: bodyBytes.byteLength,
  });
}

async function handleGetMedia(
  request: Request,
  env: Env,
  spaceId: string,
  mediaKey: string
): Promise<Response> {
  const auth = await authenticateSpaceRequest(request, env, spaceId, false);
  if ("response" in auth) return auth.response;

  if (!isValidMediaKey(mediaKey)) {
    return errorResponse(400, "Invalid media key format", "invalid_media_key");
  }

  const r2Key = `${spaceId}/${mediaKey}`;
  const object = await env.MEDIA_BUCKET.get(r2Key);
  if (!object) {
    return errorResponse(404, "Media not found", "media_not_found");
  }

  const headers: Record<string, string> = {
    ...CORS_HEADERS,
    "Content-Type": "application/octet-stream",
    "Cache-Control": "private, max-age=31536000, immutable",
    ETag: object.httpEtag,
    "Content-Length": String(object.size),
  };

  return new Response(object.body, {
    status: 200,
    headers,
  });
}

async function handleDeleteMedia(
  request: Request,
  env: Env,
  spaceId: string,
  mediaKey: string
): Promise<Response> {
  const auth = await authenticateSpaceRequest(request, env, spaceId, false);
  if ("response" in auth) return auth.response;

  if (!isValidMediaKey(mediaKey)) {
    return errorResponse(400, "Invalid media key format", "invalid_media_key");
  }

  const r2Key = `${spaceId}/${mediaKey}`;
  await env.MEDIA_BUCKET.delete(r2Key);
  return jsonResponse({ ok: true });
}

async function handleSpaceInfo(
  request: Request,
  env: Env,
  spaceId: string
): Promise<Response> {
  const auth = await authenticateSpaceRequest(request, env, spaceId, false);
  if ("response" in auth) return auth.response;

  const stats = await env.DB.prepare(
    "SELECT COUNT(*) AS op_count, COALESCE(MAX(seq), 0) AS max_seq FROM sync_ops WHERE space_id = ?"
  )
    .bind(spaceId)
    .first<{ op_count: number; max_seq: number }>();

  let mediaCount = 0;
  let mediaBytes = 0;
  let cursor: string | undefined;
  const prefix = `${spaceId}/`;

  do {
    const listed = await env.MEDIA_BUCKET.list({
      prefix,
      cursor,
      limit: 1000,
    });
    for (const obj of listed.objects) {
      mediaCount += 1;
      mediaBytes += obj.size;
    }
    cursor = listed.truncated ? listed.cursor : undefined;
  } while (cursor);

  return jsonResponse({
    ok: true,
    space_id: spaceId,
    last_seq: Math.max(Number(auth.space.last_seq), Number(stats?.max_seq ?? 0)),
    op_count: Number(stats?.op_count ?? 0),
    media_count: mediaCount,
    media_bytes: mediaBytes,
    created_at: Number(auth.space.created_at),
  });
}

function safeDecodeSegment(segment: string): string | null {
  try {
    return decodeURIComponent(segment);
  } catch {
    return null;
  }
}

export default {
  async fetch(
    request: Request,
    env: Env,
    _ctx: ExecutionContext
  ): Promise<Response> {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }

    const url = new URL(request.url);
    const { pathname } = url;

    try {
      // GET /health
      if (pathname === "/health" && request.method === "GET") {
        return jsonResponse({
          ok: true,
          service: SERVICE_NAME,
          version: SERVICE_VERSION,
        });
      }

      // POST /v1/spaces
      if (pathname === "/v1/spaces" && request.method === "POST") {
        return handleCreateSpace(request, env);
      }

      // /v1/spaces/:spaceId/media/:mediaKey
      const mediaMatch = /^\/v1\/spaces\/([^/]+)\/media\/([^/]+)$/.exec(pathname);
      if (mediaMatch) {
        const spaceId = safeDecodeSegment(mediaMatch[1]);
        const mediaKey = safeDecodeSegment(mediaMatch[2]);
        if (!spaceId || !mediaKey) {
          return errorResponse(400, "Invalid path encoding", "invalid_path");
        }
        if (request.method === "PUT") {
          return handlePutMedia(request, env, spaceId, mediaKey);
        }
        if (request.method === "GET") {
          return handleGetMedia(request, env, spaceId, mediaKey);
        }
        if (request.method === "DELETE") {
          return handleDeleteMedia(request, env, spaceId, mediaKey);
        }
        return errorResponse(405, "Method not allowed", "method_not_allowed");
      }

      // /v1/spaces/:spaceId/ops
      const opsMatch = /^\/v1\/spaces\/([^/]+)\/ops$/.exec(pathname);
      if (opsMatch) {
        const spaceId = safeDecodeSegment(opsMatch[1]);
        if (!spaceId) {
          return errorResponse(400, "Invalid path encoding", "invalid_path");
        }
        if (request.method === "POST") {
          return handlePushOps(request, env, spaceId);
        }
        if (request.method === "GET") {
          return handlePullOps(request, env, spaceId, url);
        }
        return errorResponse(405, "Method not allowed", "method_not_allowed");
      }

      // /v1/spaces/:spaceId/ws
      const wsMatch = /^\/v1\/spaces\/([^/]+)\/ws$/.exec(pathname);
      if (wsMatch) {
        const spaceId = safeDecodeSegment(wsMatch[1]);
        if (!spaceId) {
          return errorResponse(400, "Invalid path encoding", "invalid_path");
        }
        if (request.method === "GET") {
          return handleWebSocket(request, env, spaceId, url);
        }
        return errorResponse(405, "Method not allowed", "method_not_allowed");
      }

      // /v1/spaces/:spaceId/info
      const infoMatch = /^\/v1\/spaces\/([^/]+)\/info$/.exec(pathname);
      if (infoMatch) {
        const spaceId = safeDecodeSegment(infoMatch[1]);
        if (!spaceId) {
          return errorResponse(400, "Invalid path encoding", "invalid_path");
        }
        if (request.method === "GET") {
          return handleSpaceInfo(request, env, spaceId);
        }
        return errorResponse(405, "Method not allowed", "method_not_allowed");
      }

      return errorResponse(404, "Not found", "not_found");
    } catch (err) {
      console.error("Unhandled request error:", err);
      return errorResponse(500, "Internal server error", "internal_error");
    }
  },
};

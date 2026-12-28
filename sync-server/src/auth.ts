import {
  MAX_CIPHERTEXT_BYTES,
  MAX_OPS_PER_BATCH,
  type IncomingOp,
} from "./types";

const SPACE_ID_REGEX = /^[A-Za-z0-9_-]{16,64}$/;
const TOKEN_HASH_REGEX = /^[0-9a-f]{64}$/;
const MEDIA_KEY_REGEX = /^[a-zA-Z0-9._-]{1,128}$/;
const BASE64URL_REGEX = /^[A-Za-z0-9_-]+={0,2}$/;

const MAX_OP_ID_LEN = 128;
const MAX_TABLE_NAME_LEN = 64;
const MAX_RECORD_ID_LEN = 128;
const MAX_NONCE_LEN = 128;
const MAX_CLIENT_ID_LEN = 128;
const MAX_RAW_TOKEN_LEN = 512;

export function isValidSpaceId(value: unknown): value is string {
  return typeof value === "string" && SPACE_ID_REGEX.test(value);
}

export function generateSpaceId(): string {
  const bytes = new Uint8Array(24);
  crypto.getRandomValues(bytes);
  return bytesToBase64Url(bytes); // 24 bytes -> 32 URL-safe chars without padding
}

export function bytesToBase64Url(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export function isValidTokenHash(value: unknown): value is string {
  return typeof value === "string" && TOKEN_HASH_REGEX.test(value);
}

export function isValidMediaKey(value: unknown): value is string {
  if (typeof value !== "string" || !MEDIA_KEY_REGEX.test(value)) {
    return false;
  }
  return value !== "." && value !== "..";
}

export function isValidBase64Url(value: unknown): value is string {
  if (typeof value !== "string" || value.length === 0) {
    return false;
  }
  if (!BASE64URL_REGEX.test(value)) {
    return false;
  }
  const eqIndex = value.indexOf("=");
  if (eqIndex !== -1 && value.slice(eqIndex).length > 2) {
    return false;
  }
  return value.length % 4 !== 1;
}

export function estimateBase64UrlByteLength(value: string): number {
  let padding = 0;
  if (value.endsWith("==")) {
    padding = 2;
  } else if (value.endsWith("=")) {
    padding = 1;
  }
  return Math.floor((value.length * 3) / 4) - padding;
}

export async function sha256Hex(input: string): Promise<string> {
  const encoded = new TextEncoder().encode(input);
  const digest = await crypto.subtle.digest("SHA-256", encoded);
  const bytes = new Uint8Array(digest);
  let hex = "";
  for (let i = 0; i < bytes.length; i++) {
    hex += bytes[i].toString(16).padStart(2, "0");
  }
  return hex;
}

/**
 * Constant-time string comparison using UTF-8 byte XOR folding.
 * Avoids early returns on character mismatch and works identically
 * in Cloudflare Workers and Node.js.
 */
export function constantTimeEqual(a: string, b: string): boolean {
  const encoder = new TextEncoder();
  const ab = encoder.encode(a);
  const bb = encoder.encode(b);
  const maxLen = Math.max(ab.length, bb.length);
  let diff = ab.length ^ bb.length;
  for (let i = 0; i < maxLen; i++) {
    const av = i < ab.length ? ab[i] : 0;
    const bv = i < bb.length ? bb[i] : 0;
    diff |= av ^ bv;
  }
  return diff === 0;
}

export function extractAuthToken(
  request: Request,
  allowQueryParam: boolean
): string | null {
  const authHeader = request.headers.get("Authorization");
  if (authHeader) {
    const match = /^Bearer\s+(\S+)$/i.exec(authHeader.trim());
    if (match && match[1].length > 0 && match[1].length <= MAX_RAW_TOKEN_LEN) {
      return match[1];
    }
    return null;
  }

  if (allowQueryParam) {
    const url = new URL(request.url);
    const token = url.searchParams.get("token");
    if (token && token.length > 0 && token.length <= MAX_RAW_TOKEN_LEN) {
      return token;
    }
  }

  return null;
}

export async function verifyTokenHash(
  rawToken: string,
  expectedHash: string
): Promise<boolean> {
  if (!isValidTokenHash(expectedHash)) {
    return false;
  }
  const actualHash = await sha256Hex(rawToken);
  return constantTimeEqual(actualHash, expectedHash);
}

export function normalizeClientId(value: unknown): string | null {
  if (typeof value !== "string") {
    return null;
  }
  const trimmed = value.trim();
  if (trimmed.length === 0 || trimmed.length > MAX_CLIENT_ID_LEN) {
    return null;
  }
  return trimmed;
}

export function parseNonNegativeInt(
  value: string | null,
  defaultValue: number
): number | null {
  if (value === null || value === "") {
    return defaultValue;
  }
  if (!/^\d+$/.test(value)) {
    return null;
  }
  const parsed = Number(value);
  if (!Number.isSafeInteger(parsed) || parsed < 0) {
    return null;
  }
  return parsed;
}

export function parsePositiveIntInRange(
  value: string | null,
  defaultValue: number,
  min: number,
  max: number
): number | null {
  if (value === null || value === "") {
    return defaultValue;
  }
  if (!/^\d+$/.test(value)) {
    return null;
  }
  const parsed = Number(value);
  if (!Number.isSafeInteger(parsed) || parsed < min) {
    return null;
  }
  return Math.min(parsed, max);
}

export type ValidateOpsResult =
  | { ok: true; ops: IncomingOp[] }
  | { ok: false; error: string; code: string };

export function validateOps(rawOps: unknown): ValidateOpsResult {
  if (!Array.isArray(rawOps)) {
    return {
      ok: false,
      code: "invalid_ops",
      error: "'ops' must be an array",
    };
  }
  if (rawOps.length > MAX_OPS_PER_BATCH) {
    return {
      ok: false,
      code: "batch_too_large",
      error: `Maximum ${MAX_OPS_PER_BATCH} ops allowed per batch`,
    };
  }

  const ops: IncomingOp[] = [];
  for (let i = 0; i < rawOps.length; i++) {
    const item = rawOps[i];
    if (typeof item !== "object" || item === null || Array.isArray(item)) {
      return {
        ok: false,
        code: "invalid_op",
        error: `ops[${i}] must be an object`,
      };
    }
    const obj = item as Record<string, unknown>;

    if (
      typeof obj.op_id !== "string" ||
      obj.op_id.length === 0 ||
      obj.op_id.length > MAX_OP_ID_LEN
    ) {
      return {
        ok: false,
        code: "invalid_op_id",
        error: `ops[${i}].op_id must be a non-empty string (max ${MAX_OP_ID_LEN} chars)`,
      };
    }

    if (
      typeof obj.table_name !== "string" ||
      obj.table_name.length === 0 ||
      obj.table_name.length > MAX_TABLE_NAME_LEN
    ) {
      return {
        ok: false,
        code: "invalid_table_name",
        error: `ops[${i}].table_name must be a non-empty string (max ${MAX_TABLE_NAME_LEN} chars)`,
      };
    }

    if (
      typeof obj.record_id !== "string" ||
      obj.record_id.length === 0 ||
      obj.record_id.length > MAX_RECORD_ID_LEN
    ) {
      return {
        ok: false,
        code: "invalid_record_id",
        error: `ops[${i}].record_id must be a non-empty string (max ${MAX_RECORD_ID_LEN} chars)`,
      };
    }

    if (
      typeof obj.updated_at !== "number" ||
      !Number.isFinite(obj.updated_at) ||
      obj.updated_at < 0
    ) {
      return {
        ok: false,
        code: "invalid_updated_at",
        error: `ops[${i}].updated_at must be a finite non-negative number (ms)`,
      };
    }

    if (typeof obj.deleted !== "boolean") {
      return {
        ok: false,
        code: "invalid_deleted",
        error: `ops[${i}].deleted must be a boolean`,
      };
    }

    if (
      !isValidBase64Url(obj.nonce) ||
      obj.nonce.length > MAX_NONCE_LEN
    ) {
      return {
        ok: false,
        code: "invalid_nonce",
        error: `ops[${i}].nonce must be a valid base64url string (max ${MAX_NONCE_LEN} chars)`,
      };
    }

    if (!isValidBase64Url(obj.ciphertext)) {
      return {
        ok: false,
        code: "invalid_ciphertext",
        error: `ops[${i}].ciphertext must be a valid base64url string`,
      };
    }

    const decodedSize = estimateBase64UrlByteLength(obj.ciphertext);
    if (decodedSize > MAX_CIPHERTEXT_BYTES) {
      return {
        ok: false,
        code: "ciphertext_too_large",
        error: `ops[${i}].ciphertext exceeds max size of ${MAX_CIPHERTEXT_BYTES} bytes`,
      };
    }

    ops.push({
      op_id: obj.op_id,
      table_name: obj.table_name,
      record_id: obj.record_id,
      updated_at: Math.trunc(obj.updated_at),
      deleted: obj.deleted,
      nonce: obj.nonce,
      ciphertext: obj.ciphertext,
    });
  }

  return { ok: true, ops };
}

export class PayloadTooLargeError extends Error {
  constructor(maxBytes: number) {
    super(`Request body exceeds maximum size of ${maxBytes} bytes`);
    this.name = "PayloadTooLargeError";
  }
}

export async function readBodyWithLimit(
  request: Request,
  maxBytes: number
): Promise<Uint8Array> {
  const contentLengthHeader = request.headers.get("Content-Length");
  if (contentLengthHeader) {
    const contentLength = Number(contentLengthHeader);
    if (Number.isFinite(contentLength) && contentLength > maxBytes) {
      throw new PayloadTooLargeError(maxBytes);
    }
  }

  if (!request.body) {
    return new Uint8Array(0);
  }

  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;

  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      if (value) {
        total += value.byteLength;
        if (total > maxBytes) {
          await reader.cancel();
          throw new PayloadTooLargeError(maxBytes);
        }
        chunks.push(value);
      }
    }
  } finally {
    reader.releaseLock();
  }

  const result = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    result.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return result;
}

/**
 * In-memory per-IP fixed-window rate limiter for space creation.
 * NOTE: Cloudflare Worker isolates are ephemeral and run independently per PoP,
 * so this only throttles bursts hitting the same warm isolate. For strict global
 * rate limiting in production, also enable a Cloudflare WAF Rate Limiting rule
 * on POST /v1/spaces using CF-Connecting-IP.
 */
interface RateLimitEntry {
  count: number;
  resetAt: number;
}

export class InMemoryRateLimiter {
  private readonly buckets = new Map<string, RateLimitEntry>();
  private readonly maxRequests: number;
  private readonly windowMs: number;
  private readonly maxEntries: number;

  constructor(maxRequests = 20, windowMs = 10 * 60 * 1000, maxEntries = 10000) {
    this.maxRequests = maxRequests;
    this.windowMs = windowMs;
    this.maxEntries = maxEntries;
  }

  check(key: string, now = Date.now()): { allowed: boolean; retryAfterSec: number } {
    if (this.buckets.size >= this.maxEntries) {
      this.prune(now);
    }

    const existing = this.buckets.get(key);
    if (!existing || now >= existing.resetAt) {
      this.buckets.set(key, { count: 1, resetAt: now + this.windowMs });
      return { allowed: true, retryAfterSec: 0 };
    }

    if (existing.count >= this.maxRequests) {
      const retryAfterSec = Math.max(1, Math.ceil((existing.resetAt - now) / 1000));
      return { allowed: false, retryAfterSec };
    }

    existing.count += 1;
    return { allowed: true, retryAfterSec: 0 };
  }

  private prune(now: number): void {
    for (const [k, v] of this.buckets) {
      if (now >= v.resetAt) {
        this.buckets.delete(k);
      }
    }
    if (this.buckets.size >= this.maxEntries) {
      const oldestKey = this.buckets.keys().next().value;
      if (oldestKey !== undefined) {
        this.buckets.delete(oldestKey);
      }
    }
  }
}

export function getClientIp(request: Request): string {
  const cfIp = request.headers.get("CF-Connecting-IP");
  if (cfIp && cfIp.trim().length > 0) {
    return cfIp.trim();
  }
  const forwarded = request.headers.get("X-Forwarded-For");
  if (forwarded && forwarded.trim().length > 0) {
    return forwarded.split(",")[0].trim();
  }
  return "unknown";
}

export interface Env {
  DB: D1Database;
  MEDIA_BUCKET: R2Bucket;
  SPACE_ROOM: DurableObjectNamespace;
}

export interface SpaceRow {
  space_id: string;
  token_hash: string;
  last_seq: number;
  created_at: number;
  updated_at: number;
}

export interface IncomingOp {
  op_id: string;
  table_name: string;
  record_id: string;
  updated_at: number;
  deleted: boolean;
  nonce: string;
  ciphertext: string;
}

export interface SyncOpRow {
  space_id: string;
  seq: number;
  op_id: string;
  table_name: string;
  record_id: string;
  updated_at: number;
  deleted: number;
  nonce: string;
  ciphertext: string;
  created_at: number;
}

export interface WireSyncOp {
  seq: number;
  op_id: string;
  table_name: string;
  record_id: string;
  updated_at: number;
  deleted: boolean;
  nonce: string;
  ciphertext: string;
  created_at: number;
}

export interface OpAck {
  op_id: string;
  seq: number;
  duplicate: boolean;
}

export interface PushOpsResult {
  last_seq: number;
  acks: OpAck[];
  inserted: WireSyncOp[];
}

export interface PullOpsResult {
  ops: WireSyncOp[];
  last_seq: number;
  has_more: boolean;
}

export interface WsAttachment {
  spaceId: string;
  clientId: string | null;
}

export type WsIncomingMessage =
  | { type: "ping" }
  | { type: "pull"; since?: number; limit?: number }
  | { type: "push"; client_id?: string; ops: unknown };

export const SERVICE_NAME = "couple-schedule-sync";
export const SERVICE_VERSION = "1.0.0";

export const MAX_OPS_PER_BATCH = 100;
export const MAX_CIPHERTEXT_BYTES = 256 * 1024; // 256 KB decoded
export const MAX_MEDIA_BYTES = 15 * 1024 * 1024; // 15 MB
export const DEFAULT_PULL_LIMIT = 200;
export const MAX_PULL_LIMIT = 500;
export const MAX_SPACES_BODY_BYTES = 16 * 1024; // 16 KB
export const MAX_OPS_BODY_BYTES = 40 * 1024 * 1024; // 40 MB safety cap for 100 * 256KB base64url ops

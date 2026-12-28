-- Couple Schedule E2EE Sync Server - D1 Schema
-- All payload fields (nonce, ciphertext) are end-to-end encrypted on the client.
-- The server never sees plaintext schedule data or the raw auth token (only SHA-256 hash).

CREATE TABLE IF NOT EXISTS spaces (
  space_id TEXT PRIMARY KEY,
  token_hash TEXT NOT NULL,
  last_seq INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS sync_ops (
  space_id TEXT NOT NULL,
  seq INTEGER NOT NULL,
  op_id TEXT NOT NULL,
  table_name TEXT NOT NULL,
  record_id TEXT NOT NULL,
  updated_at INTEGER NOT NULL,
  deleted INTEGER NOT NULL DEFAULT 0,
  nonce TEXT NOT NULL,
  ciphertext TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (space_id, seq),
  UNIQUE (space_id, op_id),
  FOREIGN KEY (space_id) REFERENCES spaces(space_id) ON DELETE CASCADE
);

-- Fast incremental pull queries: WHERE space_id = ? AND seq > ? ORDER BY seq ASC
CREATE INDEX IF NOT EXISTS idx_sync_ops_space_seq
  ON sync_ops (space_id, seq);

-- Fast record-level lookup / inspection if needed
CREATE INDEX IF NOT EXISTS idx_sync_ops_space_table_record
  ON sync_ops (space_id, table_name, record_id);

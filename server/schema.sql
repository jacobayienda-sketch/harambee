-- Harambee Tracker sharing server (Cloudflare D1 / SQLite)
CREATE TABLE IF NOT EXISTS campaigns (
  id TEXT PRIMARY KEY,
  admin_hash TEXT NOT NULL,
  team_hash TEXT NOT NULL,
  public_id TEXT NOT NULL UNIQUE,
  info TEXT NOT NULL,
  public_html TEXT,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

-- Contributions ("c") and expenses ("e"). seq is a per-Harambee change counter clients pull from.
CREATE TABLE IF NOT EXISTS items (
  campaign_id TEXT NOT NULL,
  remote_id TEXT NOT NULL,
  kind TEXT NOT NULL,
  data TEXT,
  updated_at INTEGER NOT NULL,
  deleted INTEGER NOT NULL DEFAULT 0,
  seq INTEGER NOT NULL,
  PRIMARY KEY (campaign_id, remote_id)
);
CREATE INDEX IF NOT EXISTS items_seq ON items (campaign_id, seq);

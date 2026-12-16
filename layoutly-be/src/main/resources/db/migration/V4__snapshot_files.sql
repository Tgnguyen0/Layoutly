-- Snapshot (raw Figma JSON, Design IR, anh, asset) truoc day chi nam tren dia cuc bo cua container.
-- Render xoa dia moi lan khoi dong lai, nen luu ban sao ben vung trong PostgreSQL.
CREATE TABLE IF NOT EXISTS snapshot_files (
 id varchar(300) PRIMARY KEY,
 snapshot_id varchar(80) NOT NULL,
 path varchar(200) NOT NULL,
 content bytea NOT NULL,
 updated_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE (snapshot_id, path)
);
CREATE INDEX IF NOT EXISTS snapshot_files_snapshot ON snapshot_files(snapshot_id);

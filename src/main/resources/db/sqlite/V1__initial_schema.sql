-- Timestamps are epoch milliseconds (UTC). Money is stored in minor units (cents) as INTEGER, never REAL.

CREATE TABLE profiles (
    uuid        TEXT    PRIMARY KEY,
    name        TEXT    NOT NULL,
    first_join  INTEGER NOT NULL,
    last_seen   INTEGER NOT NULL,
    playtime_ms INTEGER NOT NULL DEFAULT 0 CHECK (playtime_ms >= 0)
);

CREATE INDEX idx_profiles_name ON profiles (name COLLATE NOCASE, last_seen);

CREATE TABLE accounts (
    uuid    TEXT    PRIMARY KEY REFERENCES profiles (uuid) ON DELETE CASCADE,
    balance INTEGER NOT NULL CHECK (balance >= 0)
);

CREATE TABLE economy_transactions (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    type        TEXT    NOT NULL CHECK (type IN ('DEPOSIT', 'WITHDRAWAL', 'TRANSFER')),
    source_uuid TEXT    REFERENCES profiles (uuid) ON DELETE SET NULL,
    target_uuid TEXT    REFERENCES profiles (uuid) ON DELETE SET NULL,
    amount      INTEGER NOT NULL CHECK (amount > 0),
    reason      TEXT    NOT NULL,
    created_at  INTEGER NOT NULL
);

CREATE INDEX idx_transactions_source ON economy_transactions (source_uuid, id);
CREATE INDEX idx_transactions_target ON economy_transactions (target_uuid, id);

CREATE TABLE ranks (
    name   TEXT    PRIMARY KEY,
    weight INTEGER NOT NULL
);

CREATE TABLE rank_permissions (
    rank       TEXT    NOT NULL REFERENCES ranks (name) ON DELETE CASCADE,
    permission TEXT    NOT NULL,
    value      INTEGER NOT NULL CHECK (value IN (0, 1)),
    PRIMARY KEY (rank, permission)
);

CREATE TABLE rank_parents (
    rank   TEXT NOT NULL REFERENCES ranks (name) ON DELETE CASCADE,
    parent TEXT NOT NULL REFERENCES ranks (name) ON DELETE CASCADE,
    PRIMARY KEY (rank, parent),
    CHECK (rank <> parent)
);

CREATE TABLE player_ranks (
    uuid TEXT NOT NULL REFERENCES profiles (uuid) ON DELETE CASCADE,
    rank TEXT NOT NULL REFERENCES ranks (name) ON DELETE CASCADE,
    PRIMARY KEY (uuid, rank)
);

CREATE INDEX idx_player_ranks_rank ON player_ranks (rank);

-- ended_at stays NULL while the player is online. Rows still open at startup were cut short by a crash.
CREATE TABLE sessions (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    uuid        TEXT    NOT NULL REFERENCES profiles (uuid) ON DELETE CASCADE,
    started_at  INTEGER NOT NULL,
    ended_at    INTEGER CHECK (ended_at IS NULL OR ended_at >= started_at),
    interrupted INTEGER NOT NULL DEFAULT 0 CHECK (interrupted IN (0, 1))
);

CREATE INDEX idx_sessions_player ON sessions (uuid, started_at);

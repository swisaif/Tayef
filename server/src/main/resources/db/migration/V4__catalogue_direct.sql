-- Ticket #164 : copie du catalogue du Direct de chaque abonnement. Migration figée une fois fusionnée : en ajouter une autre.
-- Tout est rangé par source_id (l'identifiant de la source, comme sur la box) et supprimé avec l'abonnement (ON DELETE CASCADE).
-- Un changement de source_id (autre serveur ou autre utilisateur) supprime d'abord l'ancienne copie : voir SubscriptionStore.put.
-- Aucune adresse n'est servie au navigateur depuis ces tables : les logos contiennent l'adresse du fournisseur (relais à part).
CREATE TABLE catalog_state (
    source_id       TEXT        PRIMARY KEY REFERENCES xtream_subscription (source_id) ON DELETE CASCADE,
    last_sync_at    TIMESTAMPTZ,
    live_count      INTEGER     NOT NULL DEFAULT 0,
    last_failure_at TIMESTAMPTZ,
    -- code neutre (jamais un message du fournisseur) : invalid_credentials, unreachable, blocked_address, empty_answer, too_large…
    last_failure    TEXT
);

CREATE TABLE live_category (
    source_id   TEXT    NOT NULL REFERENCES xtream_subscription (source_id) ON DELETE CASCADE,
    category_id TEXT    NOT NULL,
    name        TEXT    NOT NULL,
    parent_id   TEXT,
    position    INTEGER NOT NULL,
    PRIMARY KEY (source_id, category_id)
);

CREATE TABLE live_stream (
    source_id       TEXT    NOT NULL REFERENCES xtream_subscription (source_id) ON DELETE CASCADE,
    stream_id       TEXT    NOT NULL,
    position        INTEGER NOT NULL,
    name            TEXT    NOT NULL,
    icon            TEXT,
    category_id     TEXT,
    num             TEXT,
    archive_days    INTEGER,
    epg_channel_id  TEXT,
    PRIMARY KEY (source_id, stream_id)
);
CREATE INDEX live_stream_category ON live_stream (source_id, category_id);
CREATE INDEX live_stream_order ON live_stream (source_id, position);

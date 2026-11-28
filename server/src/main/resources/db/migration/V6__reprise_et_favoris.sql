-- Ticket #170 : reprise et favoris partagés entre la box et le web, au format de la box (ProgressRecord, FavoriteItem).
-- Migration figée une fois fusionnée.
--
-- source_id : celui de l'abonnement du compte (xtream_subscription.source_id), imposé par le serveur. Pas de clé
-- étrangère vers l'abonnement : un nouvel abonnement (autre fournisseur) a un nouveau source_id, les anciennes lignes ne
-- sont simplement plus rendues. Les lignes disparaissent avec le compte.
--
-- updated_at : heure de l'appareil (millisecondes), ramenée à l'heure du serveur si elle est dans le futur ; sert
-- seulement à « la plus récente gagne ».
-- seq : curseur de synchronisation, donné par le serveur (séquence) à chaque écriture acceptée. Jamais l'heure d'un
-- appareil : une box à l'heure fausse ou un envoi tardif ne fait rien manquer.
CREATE SEQUENCE sync_seq;

CREATE TABLE progress (
    account_id      BIGINT  NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    source_id       TEXT    NOT NULL,
    type            TEXT    NOT NULL CHECK (type IN ('MOVIE', 'EPISODE', 'SERIES')),
    content_id      TEXT    NOT NULL,
    series_id       TEXT,
    season          INTEGER,
    episode         INTEGER,
    position_ms     BIGINT  NOT NULL CHECK (position_ms >= 0),
    duration_ms     BIGINT  NOT NULL CHECK (duration_ms >= 0),
    completed       BOOLEAN NOT NULL,
    updated_at      BIGINT  NOT NULL CHECK (updated_at >= 0),
    title           TEXT,
    image           TEXT,
    extension       TEXT,
    next_content_id TEXT,
    next_season     INTEGER,
    next_number     INTEGER,
    seq             BIGINT  NOT NULL,
    PRIMARY KEY (account_id, source_id, type, content_id)
);
CREATE INDEX progress_cursor ON progress (account_id, source_id, seq);

CREATE TABLE favorite (
    account_id BIGINT  NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    source_id  TEXT    NOT NULL,
    type       TEXT    NOT NULL CHECK (type IN ('LIVE', 'MOVIE', 'SERIES')),
    item_id    TEXT    NOT NULL,
    title      TEXT    NOT NULL,
    image      TEXT,
    extension  TEXT,
    deleted    BOOLEAN NOT NULL,
    updated_at BIGINT  NOT NULL CHECK (updated_at >= 0),
    seq        BIGINT  NOT NULL,
    PRIMARY KEY (account_id, source_id, type, item_id)
);
CREATE INDEX favorite_cursor ON favorite (account_id, source_id, seq);

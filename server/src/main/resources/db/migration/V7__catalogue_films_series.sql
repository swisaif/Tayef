-- Ticket #165 : copie du catalogue des Films et des Séries, et épisodes à la demande. Migration figée une fois fusionnée.
-- Numéro V7 : V5 (appareils, #171) et V6 (reprise et favoris, #170) sont pris par des PR ouvertes ; ordre de fusion conseillé V5, V6, V7.
-- Mêmes principes que V4 : rangé par source_id, supprimé avec l'abonnement (ON DELETE CASCADE). Champ absent de la source =
-- NULL (jamais une valeur par défaut inventée : note, date d'ajout, année…). Aucune adresse n'est servie au navigateur d'ici.
ALTER TABLE catalog_state
    ADD COLUMN movie_count  INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN series_count INTEGER NOT NULL DEFAULT 0;

CREATE TABLE vod_category (
    source_id   TEXT    NOT NULL REFERENCES xtream_subscription (source_id) ON DELETE CASCADE,
    category_id TEXT    NOT NULL,
    name        TEXT    NOT NULL,
    parent_id   TEXT,
    position    INTEGER NOT NULL,
    PRIMARY KEY (source_id, category_id)
);

-- rating : note telle que la source la donne ; rating_score : sa lecture 0 à 10 (MovieRating), NULL si absente ou inexploitable.
-- extension : conteneur annoncé (mp4, mkv…), nécessaire au relais vidéo ; added_at : date d'ajout fournie par la source.
CREATE TABLE vod_stream (
    source_id    TEXT             NOT NULL REFERENCES xtream_subscription (source_id) ON DELETE CASCADE,
    stream_id    TEXT             NOT NULL,
    position     INTEGER          NOT NULL,
    name         TEXT             NOT NULL,
    icon         TEXT,
    rating       TEXT,
    rating_score DOUBLE PRECISION,
    extension    TEXT,
    category_id  TEXT,
    added_at     TIMESTAMPTZ,
    PRIMARY KEY (source_id, stream_id)
);
CREATE INDEX vod_stream_category ON vod_stream (source_id, category_id);
CREATE INDEX vod_stream_order ON vod_stream (source_id, position);

CREATE TABLE series_category (
    source_id   TEXT    NOT NULL REFERENCES xtream_subscription (source_id) ON DELETE CASCADE,
    category_id TEXT    NOT NULL,
    name        TEXT    NOT NULL,
    parent_id   TEXT,
    position    INTEGER NOT NULL,
    PRIMARY KEY (source_id, category_id)
);

CREATE TABLE series (
    source_id    TEXT             NOT NULL REFERENCES xtream_subscription (source_id) ON DELETE CASCADE,
    series_id    TEXT             NOT NULL,
    position     INTEGER          NOT NULL,
    name         TEXT             NOT NULL,
    cover        TEXT,
    rating       TEXT,
    rating_score DOUBLE PRECISION,
    category_id  TEXT,
    added_at     TIMESTAMPTZ,
    PRIMARY KEY (source_id, series_id)
);
CREATE INDEX series_category_idx ON series (source_id, category_id);
CREATE INDEX series_order ON series (source_id, position);

-- Fiche d'une série lue à la demande (get_series_info), valable jusqu'à expires_at. Liée à l'abonnement, pas à la liste des
-- séries : une actualisation de la liste ne vide pas les fiches déjà lues. Tous les champs de la fiche sont facultatifs.
CREATE TABLE series_info (
    source_id       TEXT        NOT NULL REFERENCES xtream_subscription (source_id) ON DELETE CASCADE,
    series_id       TEXT        NOT NULL,
    fetched_at      TIMESTAMPTZ NOT NULL,
    expires_at      TIMESTAMPTZ NOT NULL,
    title           TEXT,
    cover           TEXT,
    backdrop        TEXT,
    plot            TEXT,
    genre           TEXT,
    cast_names      TEXT,
    year            TEXT,
    rating          TEXT,
    trailer         TEXT,
    director        TEXT,
    episode_minutes INTEGER,
    PRIMARY KEY (source_id, series_id)
);

-- Saison, numéro et titre d'un épisode : NULL quand la source ne les donne pas (l'affichage choisit son texte).
CREATE TABLE series_episode (
    source_id  TEXT    NOT NULL,
    series_id  TEXT    NOT NULL,
    episode_id TEXT    NOT NULL,
    position   INTEGER NOT NULL,
    season     INTEGER,
    number     INTEGER,
    title      TEXT,
    plot       TEXT,
    image      TEXT,
    duration   TEXT,
    extension  TEXT,
    PRIMARY KEY (source_id, series_id, episode_id),
    FOREIGN KEY (source_id, series_id) REFERENCES series_info (source_id, series_id) ON DELETE CASCADE
);

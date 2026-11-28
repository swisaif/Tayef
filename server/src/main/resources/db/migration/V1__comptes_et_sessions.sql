-- Ticket #157 : comptes et sessions du serveur de Tayef web. Migration figée une fois fusionnée : en ajouter une autre.
-- email_key : adresse en minuscules, unique (pas d'extension PostgreSQL nécessaire).
CREATE TABLE account (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email         TEXT        NOT NULL,
    email_key     TEXT        NOT NULL UNIQUE,
    password_hash TEXT        NOT NULL,
    status        TEXT        NOT NULL CHECK (status IN ('pending', 'active', 'refused', 'suspended')),
    role          TEXT        NOT NULL CHECK (role IN ('user', 'admin')),
    created_at    TIMESTAMPTZ NOT NULL,
    decided_at    TIMESTAMPTZ
);

-- Le jeton de session n'est jamais stocké : seulement son empreinte SHA-256.
CREATE TABLE session (
    token_hash BYTEA       PRIMARY KEY,
    account_id BIGINT      NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ
);
CREATE INDEX session_account ON session (account_id);

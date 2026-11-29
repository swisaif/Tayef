-- Ticket #171 : connexion de la box par un code affiché à l'écran. Migration figée une fois fusionnée : en ajouter une autre.
-- Rien de secret en clair : le code appareil, le code affiché et le jeton de la box ne sont jamais stockés, seulement leur
-- empreinte SHA-256.

-- Un code de connexion en cours : la box affiche user_code, le sonde avec device_code, l'utilisateur le valide depuis son
-- navigateur déjà connecté. Un code se consomme une seule fois (used).
CREATE TABLE device_code (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    device_code_hash    BYTEA       NOT NULL UNIQUE,
    user_code_hash      BYTEA       NOT NULL UNIQUE,
    device_name         TEXT        NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL,
    expires_at          TIMESTAMPTZ NOT NULL,
    last_polled_at      TIMESTAMPTZ,
    approved_account_id BIGINT      REFERENCES account (id) ON DELETE CASCADE,
    used                BOOLEAN     NOT NULL DEFAULT FALSE
);
CREATE INDEX device_code_expiry ON device_code (expires_at);

-- Une box connectée : son jeton (Authorization: Bearer) ne sert qu'au compte qui l'a validé, tant que le compte est actif.
CREATE TABLE device_token (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    token_hash   BYTEA       NOT NULL UNIQUE,
    account_id   BIGINT      NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    device_name  TEXT        NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL,
    last_used_at TIMESTAMPTZ,
    revoked_at   TIMESTAMPTZ
);
CREATE INDEX device_token_account ON device_token (account_id);


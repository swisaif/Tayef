-- Ticket #160 : abonnement Xtream chiffré, une ligne par compte. Migration figée une fois fusionnée : en ajouter une autre.
-- Adresse, utilisateur et mot de passe sont chiffrés ensemble (AES-256-GCM) : rien de lisible ici. Le numéro du compte est
-- lié au chiffrement (données associées) : une ligne copiée sur un autre compte ne se déchiffre pas.
-- key_version : version de la clé qui a chiffré la ligne (rotation possible plus tard) ; nonce : 96 bits, neuf à chaque écriture.
CREATE TABLE xtream_subscription (
    account_id  BIGINT      PRIMARY KEY REFERENCES account (id) ON DELETE CASCADE,
    key_version INTEGER     NOT NULL,
    nonce       BYTEA       NOT NULL CHECK (octet_length(nonce) = 12),
    ciphertext  BYTEA       NOT NULL CHECK (octet_length(ciphertext) >= 16),
    created_at  TIMESTAMPTZ NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL
);

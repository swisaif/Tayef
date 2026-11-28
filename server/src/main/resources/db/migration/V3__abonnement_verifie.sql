-- Ticket #163 : abonnement vérifié chez le fournisseur et identifiant de source. Migration figée une fois fusionnée.
-- source_id : équivalent du `sourceId` de la box (UUID, texte). Créé à l'enregistrement ; conservé si le serveur et
-- l'utilisateur sont les mêmes, renouvelé sinon. La reprise, les favoris et le catalogue y seront rangés.
-- checked_at / expires_at / max_connections : ce que le fournisseur a répondu à la vérification ; vides si inconnus (rien
-- n'est inventé). gen_random_uuid() : PostgreSQL 13 ou plus.
ALTER TABLE xtream_subscription
    ADD COLUMN source_id       TEXT        NOT NULL DEFAULT gen_random_uuid()::text,
    ADD COLUMN checked_at      TIMESTAMPTZ,
    ADD COLUMN expires_at      TIMESTAMPTZ,
    ADD COLUMN max_connections INTEGER CHECK (max_connections >= 0);
CREATE UNIQUE INDEX xtream_subscription_source ON xtream_subscription (source_id);

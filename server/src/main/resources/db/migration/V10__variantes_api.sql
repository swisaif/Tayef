-- Ticket #214 : API des variantes d'une chaîne et des versions d'une œuvre. Migration figée une fois fusionnée.
-- variant_count (Direct seulement, comme le bouton « Versions » de la box) : nombre de toutes les entrées du groupe, écrit sur
--   l'entrée affichée ; 1 ailleurs. Écrit à la fin de chaque remplacement de section, avec le choix de l'entrée affichée.
-- Index (source, clé) : la route des variantes retrouve les entrées d'un groupe par leur clé ; sans lui, chaque demande parcourt
--   toute la section (comme l'index `(sourceId, type, variantKey)` de la box).
-- Les lignes déjà en base gardent 1 jusqu'à la prochaine synchronisation du compte, au plus 12 h.
ALTER TABLE live_stream ADD COLUMN variant_count INTEGER NOT NULL DEFAULT 1;
CREATE INDEX live_stream_variants ON live_stream (source_id, variant_key) WHERE variant_key IS NOT NULL;
CREATE INDEX vod_stream_variants ON vod_stream (source_id, variant_key) WHERE variant_key IS NOT NULL;
CREATE INDEX series_variants ON series (source_id, variant_key) WHERE variant_key IS NOT NULL;

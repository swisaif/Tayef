-- Ticket #210 : variantes et langue du catalogue, comme la box (DerivedColumns, RoomCatalogStore). Migration figée une fois fusionnée.
-- variant_key : clé de regroupement des variantes d'une même chaîne (ChannelVariants) ou des versions d'un même film ou d'une même
--   série (TitleVersions) ; NULL quand le regroupement n'est pas fiable. language : langue reconnue dans le titre (ContentLanguage),
--   NULL si inconnue ; absente du Direct (la box ne filtre jamais les chaînes par langue).
-- is_primary : l'entrée affichée d'un groupe (même catégorie, même clé) ; les autres restent en base. Choisie à la fin de chaque
--   remplacement de section, dans la même transaction.
-- Les lignes déjà en base gardent NULL / vrai (comportement d'avant) jusqu'à la prochaine synchronisation du compte, au plus 12 h :
-- aucune base n'est encore déployée, donc pas de rattrapage.
ALTER TABLE live_stream ADD COLUMN variant_key TEXT, ADD COLUMN is_primary BOOLEAN NOT NULL DEFAULT true;
ALTER TABLE vod_stream ADD COLUMN language TEXT, ADD COLUMN variant_key TEXT, ADD COLUMN is_primary BOOLEAN NOT NULL DEFAULT true;
ALTER TABLE series ADD COLUMN language TEXT, ADD COLUMN variant_key TEXT, ADD COLUMN is_primary BOOLEAN NOT NULL DEFAULT true;

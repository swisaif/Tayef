-- Ticket #166 : recherche dans la copie du catalogue. Migration figée une fois fusionnée.
-- search_key : le titre normalisé par SearchTextNormalizer de shared (accents, casse, voyelles arabes), comme la colonne indexée
-- de la box ; rempli à la synchronisation. Les lignes déjà en base restent NULL (donc introuvables) jusqu'à la prochaine
-- synchronisation du compte, au plus 12 h : aucune base n'est encore déployée, donc pas de rattrapage.
ALTER TABLE live_stream ADD COLUMN search_key TEXT;
ALTER TABLE vod_stream ADD COLUMN search_key TEXT;
ALTER TABLE series ADD COLUMN search_key TEXT;

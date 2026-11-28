# Migrations de la base du serveur (Flyway)

- Une migration par fichier, numérotée : `V1__description.sql`, `V2__…`, appliquées dans l'ordre au démarrage.
- Une migration fusionnée dans `main` n'est **jamais** modifiée : on en ajoute une nouvelle.
- Une migration n'arrive qu'avec le code et les tests qui utilisent ses tables.

---
applyTo: "app/src/main/java/**/domain/session/**,app/src/main/java/**/domain/splash/**,app/src/main/java/**/ui/splash/**,app/src/main/java/**/domain/history/**,app/src/main/java/**/domain/favorites/**,app/src/main/java/**/domain/library/**,app/src/main/java/**/domain/watchnext/**,app/src/main/java/**/MainActivity.kt,shared/src/main/kotlin/**/domain/session/**,shared/src/main/kotlin/**/domain/splash/**,shared/src/main/kotlin/**/domain/history/**,shared/src/main/kotlin/**/domain/favorites/**,shared/src/main/kotlin/**/domain/library/**,shared/src/main/kotlin/**/domain/watchnext/**"
---
# Session, démarrage, bibliothèque, Watch Next

- Continuité (D16/D19) : `SessionSnapshot` sans secret ; arrière-plan, mort du processus et sortie confirmée = 3 cas distincts ; absence ≥ 2 h (`SessionPolicy.longAbsence`, horloge injectable) → Accueil + actualisation forcée ; jamais de lecture automatique.
- Introduction (D20, `SplashPolicy` unique) : seulement nouveau démarrage sans état restaurable ou « Tout recharger » ; jamais à une restauration ou un retour d'arrière-plan. Fenêtre de préparation ≤ 4 s, jamais prolongée. Son `R.raw.tayef_startup_v2`, focus audio atténuable, coupé par Home.
- Historique (`WatchHistory`) dérivé de la progression : une carte par série ; retrait = marque horodatée, progression intacte, réapparition seulement après une lecture postérieure ; annulation 7 s.
- Favoris : `FavoriteKey(sourceId, type, id)`, état partagé `AppContainer.favoriteKeys`, écritures idempotentes ; présents dès l'ouverture d'une fiche (référence de route, pas le réseau).
- Watch Next : lien `tayef://resume/<32 hex>` exact, aucun identifiant ni URL ; jeton résolu localement (`ResumeResolver`) ; ni favoris ni LIVE publiés ; 10 cartes max ; erreur Watch Next sans effet sur la lecture.

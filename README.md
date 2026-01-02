# CookSearch (Android)

Extraction de recettes depuis des Reels Instagram via oEmbed + parsing du caption, avec sauvegarde optionnelle dans Firebase/Firestore.

## Prérequis
- JDK 17 (`JAVA_HOME` pointant vers un JDK complet).
- Android SDK/NDK via Android Studio ou `sdkmanager`.
- Compte Facebook Developer et produit **Instagram oEmbed**.
- Compte Firebase + fichier `app/google-services.json` (non versionné).

## Configuration locale
1. Place `app/google-services.json` (Firebase) dans `app/`.
2. Dans `gradle.properties` (non commité), ajoute :
   ```
   instagramOembedToken=APP_ID|APP_SECRET
   ```
   (App Access Token pour oEmbed).
3. Assure-toi que l’app Facebook est en **Live** pour interroger des Reels publics, ou teste avec des Reels postés par des comptes qui ont un rôle (admin/dev/tester) si l’app est en Dev.
4. Exporte JAVA_HOME ou configure le JDK 17 dans l’IDE.

## Build
```bash
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew assembleDebug
```

## Fonctionnement
- L’utilisateur colle/partage un lien de Reel.
- L’app appelle l’API oEmbed d’Instagram, extrait le HTML, parse le caption avec Jsoup, sépare ingrédients/étapes (heuristique simple) et affiche la fiche recette.
- Bouton “Enregistrer” : stocke la recette dans Firestore (`recipes`).

## Limitations oEmbed
- En mode Dev, seules les URLs postées par des comptes ayant un rôle sur l’app sont autorisées.
- En mode Live, les Reels publics sont accessibles. Un 400 “sandbox” survient sinon.

## Ne pas commiter
- `gradle.properties` (contient le token oEmbed).
- `app/google-services.json` (secret Firebase).

## Licences / Droits
Le contenu des Reels reste la propriété de leurs auteurs. Respecte les CGU d’Instagram et les droits d’auteur.

## Documentation légale
- Politique de confidentialité : `PRIVACY.md`
- Conditions d’utilisation : `TERMS.md`

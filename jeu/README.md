# Mouette Racaille

Jeu mobile Android : une mouette pille le port avant que la police, le drone et le faucon ne l'attrapent.

- `MouetteRacaille.apk` : l'appli à installer (Android 7 ou plus récent, sans connexion ni publicité).
- `www/` : le jeu. `dessin.js` (graphismes), `son.js` (sons et musique), `jeu.js` (règles et écrans). Il s'ouvre aussi dans un navigateur.
- `android/` : l'enveloppe Android (une seule activité, aucune dépendance).
- `outils/construire.sh` : refabrique l'APK. `outils/icone.js` : redessine l'icône.

## Mettre à jour l'appli

La clé de signature (`android/cle.keystore`) et son mot de passe (`android/cle.txt`) ne sont pas dans git. Sans eux,
Android refuse d'installer une nouvelle version par-dessus l'ancienne. Remets-les dans `android/`, augmente
`VERSION_CODE` dans `outils/construire.sh`, puis lance :

    ANDROID_HOME=/chemin/du/sdk CLE_MDP=$(cat android/cle.txt) outils/construire.sh

Police Lilita One : licence SIL OFL (`www/LICENCE-police.txt`).

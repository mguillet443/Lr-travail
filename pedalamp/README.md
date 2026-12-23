# PédalAmp

Télécommande Android moderne et non officielle pour les amplis Line 6 AMPLIFi 75 et 150 (les autres AMPLIFi ne sont pas testés), avec un mode
pédalier inspiré du FBV Shortboard MkII. Elle remplace AMPLIFi Remote, qui ne fonctionne plus sur les téléphones 64 bits.

- **Pédalier** : canaux A B C D, banque + et −, cinq interrupteurs d'effet, accordeur, pédale de volume ou de wah.
  Changer de banque ne coupe pas le son : il change au moment où l'on choisit un canal.
- **Effets** : chaîne de signal, choix des modèles, tous les réglages, enregistrement dans l'ampli avec annulation.
- **Banques** : les presets de l'ampli par banques de quatre, et vos propres listes, gardées sur le téléphone.
- **Accordeur** : celui de l'ampli, sans micro.
- **Studio** : enregistre en WAV (micro du téléphone, ou ampli branché en USB) et reconnaît accords, notes, tonalité et tempo, sans réseau. Pour le titre d'un morceau, il ouvre la recherche sonore de Google ou Shazam. La reconnaissance n'a été vérifiée que sur des cordes de synthèse, et l'entrée USB n'a pas été essayée.
- **Tablature et partition** : écrites à partir d'une prise, corrigeables note par note (case, corde, tempo, mesure, accordage), exportables en PDF, texte et MusicXML. Limites : pas de triolets, ni de bends, slides ou hammer-on ; les arpèges qui résonnent et les solos rapides demandent des retouches.
- **Pédales Bluetooth** : un tourne-page, un clavier ou les boutons de volume peuvent commander le pédalier.
- **Protection des presets** : lecture seule activée au départ, et copie automatique de tous les presets sur le téléphone à la première connexion, avec restauration vérifiée.
- **Mode démo** : tout essayer sans ampli.

Android 8.0 ou plus récent. Autorisations : les appareils Bluetooth à proximité, et le micro seulement si vous utilisez le Studio.

## Utilisation

1. Associez l'ampli dans les réglages Bluetooth d'Android et vérifiez qu'il y apparaît « Connecté ».
2. Ouvrez PédalAmp, accordez l'autorisation, puis touchez la roue dentée et l'ampli. Ensuite la connexion est automatique.
3. À la première connexion, l'application lit le dictionnaire, les presets et les modèles de l'ampli. On peut jouer pendant ce temps.

## État des vérifications

Le protocole a été validé par les auteurs d'Amplifree sur un AMPLIFi 150. PédalAmp a ses propres tests automatiques, mais
**n'a pas encore été essayé sur un vrai ampli**. À contrôler en premier : la correspondance entre « 1A » et le premier
preset de l'ampli, la pédale de volume, et l'enregistrement sur un emplacement sans importance.

Il n'y a pas de tap tempo : la commande correspondante n'est pas documentée.

## Construire

JDK 17 ou plus et SDK Android 36.1.

```
./gradlew :app:testDebugUnitTest     # tests
./gradlew :app:assembleRelease       # APK dans app/build/outputs/apk/release/
```

## Protocole, en bref

| Couche | Rôle | Fichier |
|---|---|---|
| RFCOMM / SPP | liaison série Bluetooth | `AmplifiBluetoothManager.kt` |
| RSMC | trames de 12 octets d'en-tête, CRC-16, accusés de réception | `AmplifiProtocol.kt` |
| BSP | en-tête de transport de 8 octets | `AmplifiProtocol.kt` |
| Flux | deux services : *Editor* (son en cours) et *Librarian* (presets) | `StreamLayer.kt` |
| Preset | environ 1,2 Ko : toute la chaîne de signal, indexée par la table de symboles lue dans l'ampli | `PresetCodec.kt` |

Voir `NOTICE.md` pour l'origine du code et `TONE_FORMAT.md` pour les fichiers de sons.

## Visuels

Pédales, ampli, potards, jacks et voyants sont modélisés et rendus par `art/render.py` (Blender, `pip install bpy pillow`),
sans photo ni logo de marque. `python art/render.py app/src/main/res/drawable-nodpi [noms…]` les refait.

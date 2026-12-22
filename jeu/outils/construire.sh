#!/usr/bin/env bash
# Fabrique jeu/MouetteRacaille.apk. Il faut Java 17+ et le SDK Android (ANDROID_HOME) avec platforms;android-35 et build-tools;35.0.0.
# Clé de signature : jeu/android/cle.keystore (jamais dans git), mot de passe dans CLE_MDP.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Indique le dossier du SDK Android}" "${CLE_MDP:?Indique le mot de passe de la clé}"
VERSION_CODE=1; VERSION_NOM=1.0
B="$ANDROID_HOME/build-tools/35.0.0"; P="$ANDROID_HOME/platforms/android-35/android.jar"; T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
[ -f android/cle.keystore ] || { echo "Clé android/cle.keystore absente : sans elle, pas de mise à jour possible de l'appli déjà installée." >&2; exit 1; }
mkdir -p "$T/assets" "$T/classes" "$T/dex"; cp -r www "$T/assets/www"
"$B/aapt2" compile --dir android/res -o "$T/res.zip"
"$B/aapt2" link -o "$T/a.apk" -I "$P" --manifest android/AndroidManifest.xml -A "$T/assets" --min-sdk-version 24 --target-sdk-version 35 --version-code $VERSION_CODE --version-name $VERSION_NOM "$T/res.zip"
javac -nowarn --release 11 -encoding UTF-8 -classpath "$P" -d "$T/classes" $(find android/java -name '*.java')
"$B/d8" --release --min-api 24 --lib "$P" --output "$T/dex" $(find "$T/classes" -name '*.class')
(cd "$T/dex" && zip -q "$T/a.apk" classes.dex)
"$B/zipalign" -f -p 4 "$T/a.apk" "$T/b.apk"
"$B/apksigner" sign --ks android/cle.keystore --ks-pass env:CLE_MDP --out MouetteRacaille.apk "$T/b.apk"
rm -f MouetteRacaille.apk.idsig
"$B/apksigner" verify --verbose MouetteRacaille.apk | head -4; ls -l MouetteRacaille.apk

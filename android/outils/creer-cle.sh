#!/bin/bash
# Crée la clé qui signe l'appli Android (à faire une seule fois, sur Mac, sans rien installer).
# La clé et son mot de passe restent sur cet ordinateur : garde le dossier « Namaz Vakti - cle Android » en lieu sûr.
# Sans cette clé, impossible de publier une mise à jour : il faudrait désinstaller l'appli sur chaque téléphone.
set -euo pipefail
umask 077
dossier="$HOME/Documents/Namaz Vakti - cle Android"
fichier="$dossier/cle.p12"
note="$dossier/mot-de-passe.txt"

if [ -f "$fichier" ]; then
  echo "La clé existe déjà, elle est réutilisée."
else
  mkdir -p "$dossier"
  essai="$(mktemp -d)"
  trap 'rm -rf "$essai"' EXIT
  openssl rand -hex 24 > "$note"
  openssl req -x509 -newkey rsa:4096 -sha256 -nodes -days 18250 -subj "/CN=Namaz Vakti" -keyout "$essai/cle.pem" -out "$essai/cert.pem" 2>/dev/null
  openssl pkcs12 -export -name namaz -inkey "$essai/cle.pem" -in "$essai/cert.pem" \
    -keypbe PBE-SHA1-3DES -certpbe PBE-SHA1-3DES -passout "file:$note" -out "$essai/cle.p12"
  mv "$essai/cle.p12" "$fichier"
fi

empreinte="$(openssl pkcs12 -in "$fichier" -passin "file:$note" -nokeys 2>/dev/null | openssl x509 -noout -fingerprint -sha256 | cut -d= -f2)"
[ -n "$empreinte" ] || { echo "Clé illisible : $fichier"; exit 1; }

page="https://github.com/isko7/namaz-vakti/settings/secrets/actions/new"
echo
echo "La page GitHub s'ouvre : $page"
open "$page" || true
echo
base64 < "$fichier" | tr -d '\n' | pbcopy
echo "1. La clé est copiée. Name : ANDROID_KEYSTORE. Colle (Cmd+V) dans « Secret », puis « Add secret »."
read -r -p "   Ensuite, appuie sur Entrée ici. " _ < /dev/tty
tr -d '\n' < "$note" | pbcopy
echo "2. Le mot de passe est copié. « New repository secret », Name : ANDROID_KEYSTORE_PASSWORD. Colle, puis « Add secret »."
read -r -p "   Ensuite, appuie sur Entrée ici. " _ < /dev/tty
printf %s "$empreinte" | pbcopy
echo "3. L'empreinte est copiée. Elle n'est pas secrète : colle-la dans la discussion."
echo "   $empreinte"
echo
echo "Garde une copie de ce dossier (clé USB par exemple) : $dossier"

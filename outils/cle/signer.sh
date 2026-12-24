#!/bin/bash
# Signe l'APK publié avec la clé secrète de Talos : signer.sh <entrée.apk> <sortie.apk> [lignée]
#
# La clé arrive par TALOS_CLE (« motdepasse:p12 en base64 »), un secret GitHub. L'ancienne clé
# (debug.keystore) est publique : elle ne sert plus qu'à prouver le passage à la nouvelle. La
# lignée interdit le retour en arrière : un APK signé avec l'ancienne clé est refusé par Android.
set -euo pipefail
ici=$(cd "$(dirname "$0")" && pwd)
lignee=${3:-$ici/lignee}
outils=$(ls -d "${ANDROID_HOME:?}"/build-tools/* | sort -V | tail -1)
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT; chmod 700 "$tmp"
printf '%s' "${TALOS_CLE%%:*}" > "$tmp/mdp"
printf '%s' "${TALOS_CLE#*:}" | tr -d '[:space:]' | base64 -d > "$tmp/cle.p12"
# Android 9 et plus lisent la signature v3, la seule qui connaisse les lignées.
"$outils/apksigner" sign --in "$1" --out "$2" --min-sdk-version 28 --rotation-min-sdk-version 28 \
  --v1-signing-enabled false --v2-signing-enabled false --v3-signing-enabled true --v4-signing-enabled false \
  --lineage "$lignee" \
  --ks "$ici/../../debug.keystore" --ks-pass pass:android \
  --next-signer --ks "$tmp/cle.p12" --ks-type PKCS12 --ks-pass "file:$tmp/mdp"
"$outils/apksigner" verify --min-sdk-version 28 --print-certs "$2" | grep "SHA-256 digest" | head -1

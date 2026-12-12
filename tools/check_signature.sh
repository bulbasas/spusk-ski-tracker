#!/usr/bin/env bash
# Checks that every file is signed with one key of a keystore and with nothing else.
#
#   KEYSTORE_PASSWORD=... tools/check_signature.sh <keystore> <alias> <file.apk|file.aab>...
#
# The release workflow runs it with the release key, the tests with the debug key.
set -euo pipefail

keystore=$1
alias=$2
shift 2

digest() { tr -d ': \n' | tr 'A-F' 'a-f'; }

key=$(keytool -list -v -keystore "$keystore" -alias "$alias" -storepass:env KEYSTORE_PASSWORD \
  | sed -n 's/^[[:space:]]*SHA256: //p' | head -n 1 | digest)
test -n "$key" || { echo "::error::Cannot read the key $alias from the keystore"; exit 1; }

apksigner=$(ls "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -n 1)

for file in "$@"; do
  case "$file" in
    *.apk)
      "$apksigner" verify --print-certs "$file" > signer.txt
      # "Signer #1 certificate SHA-256 digest: …" up to build-tools 36, "V2 Signer: certificate SHA-256 digest: …" from 37.
      # Every signer must be the key.
      signed=$(sed -n 's/^.*[Ss]igner.*certificate SHA-256 digest: //p' signer.txt | tr -d ': ' | tr 'A-F' 'a-f' | sort -u)
      ;;
    *)
      # An app bundle is signed as a jar.
      keytool -printcert -jarfile "$file" > signer.txt
      signed=$(sed -n 's/^[[:space:]]*SHA256: //p' signer.txt | tr -d ': ' | tr 'A-F' 'a-f' | sort -u)
      ;;
  esac
  if [ "$signed" != "$key" ]; then
    grep -i "certificate DN\|SHA-256\|Owner:\|SHA256" signer.txt || cat signer.txt # public data of the certificates
    echo "::error::$file is not signed with the key $alias"
    exit 1
  fi
  echo "$file: signed with the key, SHA-256 $signed"
done
rm -f signer.txt

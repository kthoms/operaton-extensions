#!/usr/bin/env bash
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0

# Regenerates the throwaway test certificates of this folder (valid for 100 years, password "changeit"):
#   ca.pem                 CA that signs the server and the client certificates
#   other-ca.pem           a second CA nobody trusts
#   server.p12             server certificate (CN=localhost, SAN localhost and 127.0.0.1) signed by ca
#   alice.p12              client certificate CN=alice signed by ca
#   rogue.p12              client certificate CN=alice signed by other-ca
#   trust.p12              trust store holding ca.pem only
# Never use these files outside tests.
set -euo pipefail
cd "$(dirname "$0")"
PW=changeit
DAYS=36500
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

mkca() { # name
  openssl req -x509 -newkey rsa:2048 -nodes -keyout "$tmp/$1.key" -out "$1.pem" -days $DAYS -subj "/CN=$1 test CA"
}
mkleaf() { # name ca subject [san]
  openssl req -newkey rsa:2048 -nodes -keyout "$tmp/$1.key" -out "$tmp/$1.csr" -subj "$3"
  { echo "basicConstraints=CA:FALSE"; [ -z "${4:-}" ] || echo "subjectAltName=$4"; } > "$tmp/$1.ext"
  openssl x509 -req -in "$tmp/$1.csr" -CA "$2.pem" -CAkey "$tmp/$2.key" -CAcreateserial -out "$tmp/$1.crt" -days $DAYS -extfile "$tmp/$1.ext"
  openssl pkcs12 -export -inkey "$tmp/$1.key" -in "$tmp/$1.crt" -certfile "$2.pem" -name "$1" -out "$1.p12" -passout "pass:$PW"
}
mkca ca
mkca other-ca
mkleaf server ca "/CN=localhost" "DNS:localhost,IP:127.0.0.1"
mkleaf alice ca "/CN=alice"
mkleaf rogue other-ca "/CN=alice"
rm -f trust.p12
keytool -importcert -noprompt -alias ca -file ca.pem -keystore trust.p12 -storetype PKCS12 -storepass "$PW"

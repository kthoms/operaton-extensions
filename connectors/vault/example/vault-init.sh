#!/bin/sh
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
#
# Starts a Vault development server (in memory, unsealed, throwaway root token) and creates what the
# example uses: the Transit engine with the keys kyc-documents (derived: every ciphertext is bound to
# its customer id) and kyc-fingerprint (HMAC). Used by compose.yaml and by the example's integration test.
set -eu
export VAULT_ADDR=http://127.0.0.1:8200
vault server -dev -dev-listen-address=0.0.0.0:8200 &
server=$!
until vault status >/dev/null 2>&1; do sleep 1; done
vault secrets enable transit
vault write -f transit/keys/kyc-documents derived=true
vault write -f transit/keys/kyc-fingerprint
echo "kyc transit keys ready"
wait "$server"

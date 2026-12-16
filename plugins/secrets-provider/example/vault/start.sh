#!/bin/sh
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
#
# Starts the Vault dev server and stores the example's throwaway CRM token at secret/crm (key api-token).
set -eu
vault server -dev -dev-listen-address=0.0.0.0:8200 &
server=$!
export VAULT_ADDR=http://127.0.0.1:8200 VAULT_TOKEN="$VAULT_DEV_ROOT_TOKEN_ID"
until vault status >/dev/null 2>&1; do sleep 1; done
vault kv put secret/crm api-token=crm-demo-token-2026 >/dev/null
wait "$server"

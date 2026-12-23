#!/usr/bin/env bash
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0

# Creates demo-service-account.json: a throwaway RSA key in the shape of a Google service account key,
# good only for the fake Google (WireMock) of compose.yaml. Needs openssl and python3.
set -euo pipefail
cd "$(dirname "$0")/.."
KEY="$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 2>/dev/null)"
KEY="$KEY" python3 - <<'PY' > demo-service-account.json
import json, os
print(json.dumps({
    "type": "service_account",
    "project_id": "demo-project",
    "private_key_id": "demo",
    "private_key": os.environ["KEY"] + "\n",
    "client_email": "onboarding@demo-project.iam.gserviceaccount.com",
    "client_id": "100000000000000000000",
    "token_uri": "http://localhost:8089/token",
}, indent=2))
PY
echo "wrote demo-service-account.json"

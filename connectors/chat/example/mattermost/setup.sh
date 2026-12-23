#!/usr/bin/env bash
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0

# Prepares the Mattermost of compose.yaml for the example: admin user, team "demo", channel
# "approvals" and a personal access token. Prints the environment for the application:
#
#   eval "$(example/mattermost/setup.sh)" && ./mvnw -pl example spring-boot:run     (from connectors/chat)
#
# Throwaway credentials: admin / Admin-pass-1234!. Needs curl and python3.
set -euo pipefail

URL=${MATTERMOST_URL:-http://localhost:8065}
API="$URL/api/v4"
PASSWORD='Admin-pass-1234!'
json() { python3 -c "import sys,json; print(json.load(sys.stdin)$1)"; }

until curl -fsS "$API/system/ping" >/dev/null 2>&1; do
  echo "waiting for Mattermost at $URL ..." >&2
  sleep 5
done

# the first user becomes the system administrator; later runs only log in
curl -sS -X POST "$API/users" -H 'Content-Type: application/json' \
  -d "{\"email\":\"admin@example.com\",\"username\":\"admin\",\"password\":\"$PASSWORD\"}" >/dev/null || true
SESSION=$(curl -sS -i -X POST "$API/users/login" -H 'Content-Type: application/json' \
  -d "{\"login_id\":\"admin\",\"password\":\"$PASSWORD\"}" | tr -d '\r' | awk 'tolower($1)=="token:" {print $2}')
[[ -n "$SESSION" ]] || { echo "login as admin failed" >&2; exit 1; }
AUTH="Authorization: Bearer $SESSION"

curl -sS -X POST "$API/teams" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"demo","display_name":"Demo","type":"O"}' >/dev/null || true
TEAM_ID=$(curl -sS "$API/teams/name/demo" -H "$AUTH" | json '["id"]')
curl -sS -X POST "$API/channels" -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"team_id\":\"$TEAM_ID\",\"name\":\"approvals\",\"display_name\":\"Approvals\",\"type\":\"O\"}" >/dev/null || true
USER_ID=$(curl -sS "$API/users/me" -H "$AUTH" | json '["id"]')
TOKEN=$(curl -sS -X POST "$API/users/$USER_ID/tokens" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"description":"chat connector example"}' | json '["token"]')

echo "export MATTERMOST_URL='$URL'"
echo "export MATTERMOST_TOKEN='$TOKEN'"

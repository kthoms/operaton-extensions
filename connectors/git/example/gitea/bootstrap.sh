#!/bin/sh
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
#
# Starts Gitea for the example and, once it answers, creates a throwaway user, the repository
# demo/deployments with the file deploy/values.yaml, and the marker file /tmp/ready. The credentials
# below are for this example only; nothing real is protected by them.
set -eu

USER_NAME=demo
USER_PASSWORD=demo-password-123
API=http://127.0.0.1:3000/api/v1

(
  until curl -fsS http://127.0.0.1:3000/api/healthz >/dev/null 2>&1; do sleep 1; done
  gitea -c "$GITEA_APP_INI" admin user create --username "$USER_NAME" --password "$USER_PASSWORD" \
    --email demo@example.com --admin --must-change-password=false
  curl -fsS -u "$USER_NAME:$USER_PASSWORD" -H 'Content-Type: application/json' -X POST "$API/user/repos" \
    -d '{"name":"deployments","auto_init":true,"default_branch":"main"}' >/dev/null
  # base64 of "image:\n  tag: 1.0.0\n"
  curl -fsS -u "$USER_NAME:$USER_PASSWORD" -H 'Content-Type: application/json' -X POST \
    "$API/repos/$USER_NAME/deployments/contents/deploy/values.yaml" \
    -d '{"content":"aW1hZ2U6CiAgdGFnOiAxLjAuMAo=","message":"Add the deployment values"}' >/dev/null
  touch /tmp/ready
  echo "bootstrap complete"
) &

exec /usr/local/bin/docker-entrypoint.sh

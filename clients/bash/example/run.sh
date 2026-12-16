#!/usr/bin/env bash
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
#
# Deploys the credit-check process and starts loan requests (run from clients/bash):
#
#   example/run.sh deploy                    deploy example/credit-check.bpmn
#   example/run.sh start CUSTOMER AMOUNT     start a loan request, print the instance id
#   example/run.sh result INSTANCE_ID        print the end event and the variables of an instance
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
URL="${OPERATON_URL:-http://localhost:8080/engine-rest}"

die() { echo "run.sh: $*" >&2; exit 1; }

# The credentials reach curl through its configuration on stdin (-K -), so they do not show in the
# process list. A line break would end the config line and start new curl options: refused.
AUTH_CONFIG=""
if [ -n "${OPERATON_USER:-}" ]; then
  credentials="$OPERATON_USER:${OPERATON_PASSWORD:?OPERATON_PASSWORD is required with OPERATON_USER}"
  case "$credentials" in
    *$'\n'* | *$'\r'*) die "OPERATON_USER and OPERATON_PASSWORD must not contain a line break" ;;
  esac
  escaped="${credentials//\\/\\\\}"
  AUTH_CONFIG="$(printf 'user = "%s"\n' "${escaped//\"/\\\"}")"
  unset credentials escaped
fi

api() {
  if [ -n "$AUTH_CONFIG" ]; then
    printf '%s\n' "$AUTH_CONFIG" | curl -fsS -K - "$@"
  else
    curl -fsS "$@"
  fi
}

case "${1:-}:$#" in
  deploy:1)
    api -X POST "$URL/deployment/create" \
      -F deployment-name=credit-check -F enable-duplicate-filtering=true \
      -F "data=@$HERE/credit-check.bpmn" | jq -r '"deployed: \(.id)"' ;;
  start:3)
    [[ "$3" =~ ^[0-9]+$ ]] || die "AMOUNT must be a whole number, got '$3'"
    api -X POST "$URL/process-definition/key/credit-check/start" -H 'Content-Type: application/json' \
      --data-binary "$(jq -cn --arg c "$2" --argjson a "$3" \
        '{businessKey: "loan-\($c)-\($a)", variables: {customerId: {value: $c, type: "String"}, amount: {value: $a, type: "Long"}}}')" |
      jq -r .id ;;
  result:2)
    state="$(api "$URL/history/process-instance/$2" | jq -r .state)"
    echo "state: $state"
    if [ "$state" = COMPLETED ]; then
      echo "ended in: $(api "$URL/history/activity-instance?processInstanceId=$2&activityType=noneEndEvent" | jq -r '.[0].activityName')"
    fi
    api "$URL/history/variable-instance?processInstanceId=$2" | jq -r '.[] | "\(.name) = \(.value) (\(.type))"' ;;
  *) die "usage: run.sh deploy | start CUSTOMER AMOUNT | result INSTANCE_ID" ;;
esac

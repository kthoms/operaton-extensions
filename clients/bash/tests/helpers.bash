# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
#
# Shared helpers of the bats tests. Integration tests need a running engine: OPERATON_URL
# (default http://localhost:8080/engine-rest) and OPERATON_VERSION (only logged).
# shellcheck shell=bash disable=SC2034 # WORKER_PID and WORKER_RC are read by the tests

ETC_TEST_LIB="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/operaton-etc.sh"
ETC_TEST_FIXTURES="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/fixtures"
OPERATON_URL="${OPERATON_URL:-http://localhost:8080/engine-rest}"
OPERATON_URL="${OPERATON_URL%/}"
export ETC_TEST_LIB ETC_TEST_FIXTURES OPERATON_URL

# api METHOD PATH [BODY] - a REST call against the test engine; fails on a non-2xx status.
api() {
  local method="$1" path="$2" body="${3:-}"
  if [ -n "$body" ]; then
    curl -fsS -X "$method" -H 'Content-Type: application/json' --data-binary "$body" "$OPERATON_URL$path"
  else
    curl -fsS -X "$method" "$OPERATON_URL$path"
  fi
}

# deploy_fixture FILE - deploys a BPMN file from tests/fixtures (duplicates are filtered).
deploy_fixture() {
  curl -fsS -X POST "$OPERATON_URL/deployment/create" \
    -F "deployment-name=operaton-etc-tests" \
    -F "enable-duplicate-filtering=true" \
    -F "data=@$ETC_TEST_FIXTURES/$1" >/dev/null
}

# new_topic - a topic unique to this test.
new_topic() {
  printf 'etc-test-%s-%s-%s' "${BATS_TEST_NUMBER:-0}" "$$" "$RANDOM"
}

# start_instance TOPIC [VARIABLES_JSON] [BUSINESS_KEY] - starts etc-task and prints its id.
start_instance() {
  local topic="$1" vars="${2:-}" key="${3:-}"
  [ -n "$vars" ] || vars='{}'
  api POST /process-definition/key/etc-task/start "$(jq -cn --arg t "$topic" --argjson v "$vars" --arg k "$key" \
    '{variables: ({topic: {value: $t, type: "String"}} + $v)} + (if $k == "" then {} else {businessKey: $k} end)')" |
    jq -r .id
}

# wait_until SECONDS COMMAND... - polls COMMAND every 200 ms until it succeeds; fails after SECONDS.
wait_until() {
  local limit="$1"; shift
  local deadline=$((SECONDS + limit))
  until "$@"; do
    if [ "$SECONDS" -ge "$deadline" ]; then
      echo "timed out after ${limit}s waiting for: $*" >&2
      return 1
    fi
    sleep 0.2
  done
}

# instance_ended ID - true when the process instance has ended.
instance_ended() {
  [ "$(api GET "/history/process-instance/$1" | jq -r .state)" = COMPLETED ]
}

# end_event ID - the id of the end event the instance ended in.
end_event() {
  api GET "/history/activity-instance?processInstanceId=$1&activityType=noneEndEvent" | jq -r '.[0].activityId'
}

# hist_var ID NAME - the history variable NAME of instance ID as {value, type}.
hist_var() {
  api GET "/history/variable-instance?processInstanceId=$1&variableName=$2&deserializeValues=false" |
    jq -c '.[0] | {value, type}'
}

# incident_of ID - the first incident of instance ID ({incidentMessage, ...}), or empty.
incident_of() {
  api GET "/incident?processInstanceId=$1" | jq -c '.[0] // empty'
}

has_incident() { [ -n "$(incident_of "$1")" ]; }

# write_worker FILE <<'EOF' ... EOF - writes a worker script that sources the library first.
write_worker() {
  {
    echo '#!/usr/bin/env bash'
    echo 'set -euo pipefail'
    # shellcheck disable=SC2016 # expanded by the worker script, not here
    echo 'source "$ETC_TEST_LIB"'
    cat
  } >"$1"
  chmod +x "$1"
}

# start_worker FILE - runs a worker script in the background (output in FILE.log).
start_worker() {
  "$1" >"$1.log" 2>&1 &
  WORKER_PID=$!
  export WORKER_PID
}

# stop_worker - sends TERM to the worker, waits for it and sets WORKER_RC to its exit status.
# (Not usable in a command substitution: a subshell cannot wait for the worker.)
stop_worker() {
  WORKER_RC=0
  [ -n "${WORKER_PID:-}" ] || return 0
  kill -TERM "$WORKER_PID" 2>/dev/null || true
  wait "$WORKER_PID" || WORKER_RC=$?
  WORKER_PID=""
}

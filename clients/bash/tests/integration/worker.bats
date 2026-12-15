#!/usr/bin/env bats
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
#
# Integration tests against a real engine (operaton/operaton:$OPERATON_VERSION at $OPERATON_URL):
# every test starts instances of tests/fixtures/etc-task.bpmn on its own topic, runs a worker and
# asserts the process result in the engine's history.

# shellcheck disable=SC2034 # WORKER_PID is read by the helpers

setup_file() {
  load ../helpers
  curl -fsS "$OPERATON_URL/engine" >/dev/null ||
    { echo "no engine at $OPERATON_URL (start one: .github/scripts/operaton-engine.sh start <version>)" >&2; return 1; }
  echo "# engine: $OPERATON_URL (Operaton ${OPERATON_VERSION:-unknown})" >&3
  deploy_fixture etc-task.bpmn
}

# lock_expiry ID - the lockExpirationTime of the (first) external task of instance ID.
lock_expiry() {
  api GET "/external-task?processInstanceId=$1" | jq -r '.[0].lockExpirationTime'
}

# lock_moved ID FIRST - true when the lockExpirationTime of instance ID differs from FIRST.
lock_moved() {
  local now
  now="$(lock_expiry "$1")"
  [ "$now" != null ] && [ "$now" != "$2" ]
}

# lock_ahead ID SECONDS - true when the lock of instance ID expires more than SECONDS from now
# (the engine's timestamps like 2026-12-15T07:26:15.123+0000 are compared with this machine's clock).
lock_ahead() {
  local expiry
  expiry="$(api GET "/external-task?processInstanceId=$1" |
    jq -r '.[0].lockExpirationTime // empty
      | capture("^(?<d>[0-9T:-]{19})(\\.[0-9]+)?(?<s>[+-])(?<h>[0-9]{2})(?<m>[0-9]{2})$")
      | ((.d | strptime("%Y-%m-%dT%H:%M:%S") | mktime) - (if .s == "+" then 1 else -1 end) * ((.h | tonumber) * 3600 + (.m | tonumber) * 60))')"
  [ -n "$expiry" ] && [ "$((expiry - $(date +%s)))" -gt "$2" ]
}

# count_lines FILE N - true when FILE has at least N lines.
count_lines() {
  [ -f "$1" ] && [ "$(wc -l <"$1")" -ge "$2" ]
}

setup() {
  load ../helpers
  TOPIC="$(new_topic)"
  WORKER="$BATS_TEST_TMPDIR/worker.sh"
  export TOPIC ETC_BASE_URL="$OPERATON_URL" ETC_ASYNC_RESPONSE_TIMEOUT=5000 ETC_LOG_LEVEL=debug
  WORKER_PID=""
}

teardown() {
  stop_worker
  # the worker's log is shown for a failed test only
  if [ -z "${BATS_TEST_COMPLETED:-}" ] && [ -f "$WORKER.log" ]; then
    echo "# worker exit status: $WORKER_RC" >&3
    sed 's/^/# worker: /' "$WORKER.log" >&3
  fi
}

@test "an executable handler completes the task with typed variables" {
  cat >"$BATS_TEST_TMPDIR/handler.sh" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
source "$ETC_LIB"
amount="$(etc_var amount)"
etc_set approved "$([ "$amount" -le 5000 ] && echo true || echo false)" Boolean
etc_set score 710 Integer
etc_set big 9007199254740993 Long
etc_set ratio 0.25 Double
etc_set label "Ada's \"loan\"" String
etc_set code 007
etc_set details '{"limits":[1,2]}' Json
etc_set decidedAt 2026-12-15T10:00:00.000+0000 Date
etc_set nothing "" Null
EOF
  chmod +x "$BATS_TEST_TMPDIR/handler.sh"
  write_worker "$WORKER" <<EOF
etc_subscribe "\$TOPIC" "$BATS_TEST_TMPDIR/handler.sh" --vars amount
etc_run
EOF
  local id
  id="$(start_instance "$TOPIC" '{"amount":{"value":1200,"type":"Integer"}}')"
  start_worker "$WORKER"
  # well within the default lock duration (30 s): the lock renewal must not hold the outcome back
  wait_until 10 instance_ended "$id"

  [ "$(end_event "$id")" = Done ]
  [ "$(hist_var "$id" approved)" = '{"value":true,"type":"Boolean"}' ]
  [ "$(hist_var "$id" score)" = '{"value":710,"type":"Integer"}' ]
  [ "$(hist_var "$id" big)" = '{"value":9007199254740993,"type":"Long"}' ]
  [ "$(hist_var "$id" ratio)" = '{"value":0.25,"type":"Double"}' ]
  [ "$(hist_var "$id" label)" = '{"value":"Ada'"'"'s \"loan\"","type":"String"}' ]
  [ "$(hist_var "$id" code)" = '{"value":"007","type":"String"}' ]
  [ "$(hist_var "$id" details | jq -r .type)" = Json ]
  [ "$(hist_var "$id" details | jq -c '.value | fromjson')" = '{"limits":[1,2]}' ]
  [ "$(hist_var "$id" decidedAt | jq -r .type)" = Date ]
  [ "$(hist_var "$id" nothing)" = '{"value":null,"type":"Null"}' ]
  stop_worker
  [ "$WORKER_RC" = 0 ]
}

@test "a function handler raises a BPMN error caught by the boundary event" {
  write_worker "$WORKER" <<'EOF'
check() { etc_set reason "score below 300"; etc_bpmn_error REJECTED "customer rejected"; }
etc_subscribe "$TOPIC" check
etc_run
EOF
  local id
  id="$(start_instance "$TOPIC")"
  start_worker "$WORKER"
  wait_until 60 instance_ended "$id"
  [ "$(end_event "$id")" = Rejected ]
  [ "$(hist_var "$id" reason)" = '{"value":"score below 300","type":"String"}' ]
}

@test "a failing handler is retried with a counted-down retry counter, then succeeds" {
  write_worker "$WORKER" <<'EOF'
flaky() {
  if [ -z "$(etc_task retries)" ]; then echo "first attempt fails" >&2; exit 1; fi
  etc_set retriesSeen "$(etc_task retries)" Integer
}
etc_subscribe "$TOPIC" flaky --retries 3 --retry-timeout 0
etc_run
EOF
  local id
  id="$(start_instance "$TOPIC")"
  start_worker "$WORKER"
  wait_until 60 instance_ended "$id"
  [ "$(end_event "$id")" = Done ]
  [ "$(hist_var "$id" retriesSeen)" = '{"value":2,"type":"Integer"}' ]
}

@test "the last failed attempt raises an incident carrying the handler's stderr" {
  write_worker "$WORKER" <<'EOF'
broken() { echo "scoring service: connection refused" >&2; exit 4; }
etc_subscribe "$TOPIC" broken --retries 1
etc_run
EOF
  local id
  id="$(start_instance "$TOPIC")"
  start_worker "$WORKER"
  wait_until 60 has_incident "$id"
  [ "$(incident_of "$id" | jq -r .incidentMessage)" = "handler broken exited with status 4" ]
  local task
  task="$(api GET "/external-task?processInstanceId=$id" | jq -r '.[0].id')"
  [ "$(api GET "/external-task/$task" | jq -r .retries)" = 0 ]
  [[ "$(api GET "/external-task/$task/errorDetails")" == *"connection refused"* ]]
}

@test "etc_fail with zero retries raises an incident at once" {
  write_worker "$WORKER" <<'EOF'
give_up() { etc_fail "credit bureau unavailable" "HTTP 503" 0; }
etc_subscribe "$TOPIC" give_up
etc_run
EOF
  local id
  id="$(start_instance "$TOPIC")"
  start_worker "$WORKER"
  wait_until 60 has_incident "$id"
  [ "$(incident_of "$id" | jq -r .incidentMessage)" = "credit bureau unavailable" ]
}

@test "the lock is extended while a handler runs longer than the lock duration" {
  write_worker "$WORKER" <<'EOF'
slow() {
  touch "$BATS_TEST_TMPDIR/started"
  local n=0
  while [ ! -f "$BATS_TEST_TMPDIR/latch" ] && [ "$n" -lt 600 ]; do sleep 0.1; n=$((n + 1)); done
  [ -f "$BATS_TEST_TMPDIR/latch" ]
}
etc_subscribe "$TOPIC" slow --lock-duration 2000
etc_run
EOF
  export BATS_TEST_TMPDIR
  local id
  id="$(start_instance "$TOPIC")"
  start_worker "$WORKER"
  wait_until 30 test -f "$BATS_TEST_TMPDIR/started"
  local first
  first="$(lock_expiry "$id")"
  [ "$first" != null ]
  # the handler waits for the latch: only the lock renewal can move the expiry meanwhile
  wait_until 10 lock_moved "$id" "$first"
  touch "$BATS_TEST_TMPDIR/latch"
  wait_until 60 instance_ended "$id"
  [ "$(end_event "$id")" = Done ]
}

@test "etc_unlock returns the task to the engine, which hands it out again" {
  write_worker "$WORKER" <<'EOF'
once() {
  if [ ! -f "$BATS_TEST_TMPDIR/unlocked" ]; then touch "$BATS_TEST_TMPDIR/unlocked"; etc_unlock; fi
  etc_set secondRun true Boolean
}
etc_subscribe "$TOPIC" once
etc_run
EOF
  export BATS_TEST_TMPDIR
  local id
  id="$(start_instance "$TOPIC")"
  start_worker "$WORKER"
  wait_until 60 instance_ended "$id"
  [ -f "$BATS_TEST_TMPDIR/unlocked" ]
  [ "$(hist_var "$id" secondRun)" = '{"value":true,"type":"Boolean"}' ]
}

@test "the business key filter and the variable list limit what the worker gets" {
  write_worker "$WORKER" <<'EOF'
only_a() {
  etc_has_var hidden && { echo "hidden variable was fetched" >&2; exit 1; }
  etc_set seen "$(etc_var visible)"
}
etc_subscribe "$TOPIC" only_a --business-key key-a --vars visible
etc_run
EOF
  local a b
  a="$(start_instance "$TOPIC" '{"visible":{"value":"yes","type":"String"},"hidden":{"value":"no","type":"String"}}' key-a)"
  b="$(start_instance "$TOPIC" '{}' key-b)"
  start_worker "$WORKER"
  wait_until 60 instance_ended "$a"
  [ "$(hist_var "$a" seen)" = '{"value":"yes","type":"String"}' ]
  [ "$(api GET "/external-task?processInstanceId=$b" | jq -r '.[0].workerId')" = null ]
  run instance_ended "$b"
  [ "$status" -ne 0 ]
}

@test "no more handlers run at once than ETC_MAX_TASKS" {
  write_worker "$WORKER" <<'EOF'
count() {
  local dir="$BATS_TEST_TMPDIR/running" n=0
  mkdir -p "$dir"; touch "$dir/$ETC_TASK_ID"
  # wait (bounded) until a second handler is registered, or the test released everybody
  while [ "$(find "$dir" -type f | wc -l)" -lt 2 ] && [ ! -f "$BATS_TEST_TMPDIR/release" ] && [ "$n" -lt 100 ]; do
    sleep 0.1; n=$((n + 1))
  done
  find "$dir" -type f | wc -l | tr -d ' ' >>"$BATS_TEST_TMPDIR/concurrency"
  # stay registered until released: a third handler running at once would see three
  n=0
  while [ ! -f "$BATS_TEST_TMPDIR/release" ] && [ "$n" -lt 100 ]; do sleep 0.1; n=$((n + 1)); done
  rm "$dir/$ETC_TASK_ID"
}
etc_subscribe "$TOPIC" count
etc_run
EOF
  export BATS_TEST_TMPDIR ETC_MAX_TASKS=2
  local ids=() i
  for i in 1 2 3 4 5; do ids+=("$(start_instance "$TOPIC")"); done
  start_worker "$WORKER"
  # two handlers run at once and both saw each other; nothing else can start while they wait
  wait_until 30 count_lines "$BATS_TEST_TMPDIR/concurrency" 2
  touch "$BATS_TEST_TMPDIR/release"
  for i in "${ids[@]}"; do wait_until 60 instance_ended "$i"; done
  [ "$(wc -l <"$BATS_TEST_TMPDIR/concurrency")" -eq 5 ]
  [ "$(sort -n "$BATS_TEST_TMPDIR/concurrency" | tail -n 1)" -le 2 ]
  [ "$(grep -c '^2$' "$BATS_TEST_TMPDIR/concurrency")" -ge 2 ]
  [ "$(sort -n "$BATS_TEST_TMPDIR/concurrency" | tail -n 1)" -eq 2 ]
}

@test "TERM stops fetching and lets the running handler finish" {
  write_worker "$WORKER" <<'EOF'
slow() { touch "$BATS_TEST_TMPDIR/started"; sleep 2; etc_set finished true Boolean; }
etc_subscribe "$TOPIC" slow
etc_run
EOF
  export BATS_TEST_TMPDIR
  local id
  id="$(start_instance "$TOPIC")"
  start_worker "$WORKER"
  wait_until 30 test -f "$BATS_TEST_TMPDIR/started"
  stop_worker
  [ "$WORKER_RC" = 0 ]
  instance_ended "$id"
  [ "$(hist_var "$id" finished)" = '{"value":true,"type":"Boolean"}' ]
}

@test "an engine error is logged with its status and message, and the worker backs off" {
  write_worker "$WORKER" <<'EOF'
noop() { :; }
etc_subscribe "$TOPIC" noop
etc_run
EOF
  export ETC_BASE_URL="$OPERATON_URL/no-such-api" ETC_BACKOFF_INITIAL=100 ETC_BACKOFF_MAX=200
  start_worker "$WORKER"
  wait_until 30 grep -q "fetchAndLock failed (2 in a row)" "$WORKER.log"
  grep -q "POST /external-task/fetchAndLock failed: HTTP 404" "$WORKER.log"
}

@test "etc_extend_lock from a handler moves the lock far ahead without the automatic renewal" {
  write_worker "$WORKER" <<'EOF'
long_job() {
  etc_extend_lock 60000
  touch "$BATS_TEST_TMPDIR/extended"
  local n=0
  while [ ! -f "$BATS_TEST_TMPDIR/latch" ] && [ "$n" -lt 600 ]; do sleep 0.1; n=$((n + 1)); done
  [ -f "$BATS_TEST_TMPDIR/latch" ]
}
etc_subscribe "$TOPIC" long_job --lock-duration 2000
etc_run
EOF
  export BATS_TEST_TMPDIR ETC_AUTO_EXTEND_LOCK=false
  local id
  id="$(start_instance "$TOPIC")"
  start_worker "$WORKER"
  wait_until 30 test -f "$BATS_TEST_TMPDIR/extended"
  # a lock duration of 2 s: only the handler's own call can put the expiry about a minute ahead
  wait_until 10 lock_ahead "$id" 50
  touch "$BATS_TEST_TMPDIR/latch"
  wait_until 60 instance_ended "$id"
  [ "$(end_event "$id")" = Done ]
}

@test "one worker serves two topics with their own handlers" {
  write_worker "$WORKER" <<'EOF'
alpha() { etc_set handledBy alpha; }
beta() { etc_set handledBy beta; }
etc_subscribe "$TOPIC-a" alpha
etc_subscribe "$TOPIC-b" beta
etc_run
EOF
  local a b
  a="$(start_instance "$TOPIC-a")"
  b="$(start_instance "$TOPIC-b")"
  start_worker "$WORKER"
  wait_until 60 instance_ended "$a"
  wait_until 60 instance_ended "$b"
  [ "$(hist_var "$a" handledBy)" = '{"value":"alpha","type":"String"}' ]
  [ "$(hist_var "$b" handledBy)" = '{"value":"beta","type":"String"}' ]
}

@test "a per-topic retries setting raises an incident on that topic only" {
  write_worker "$WORKER" <<'EOF'
good() { etc_set handledBy good; }
bad() { echo "bad topic always fails" >&2; exit 3; }
etc_subscribe "$TOPIC-good" good
etc_subscribe "$TOPIC-bad" bad --retries 1
etc_run
EOF
  local good bad
  good="$(start_instance "$TOPIC-good")"
  bad="$(start_instance "$TOPIC-bad")"
  start_worker "$WORKER"
  wait_until 60 instance_ended "$good"
  wait_until 60 has_incident "$bad"
  [ "$(end_event "$good")" = Done ]
  [ "$(hist_var "$good" handledBy)" = '{"value":"good","type":"String"}' ]
  [ "$(incident_of "$bad" | jq -r .incidentMessage)" = "handler bad exited with status 3" ]
  [ "$(api GET "/external-task?processInstanceId=$bad" | jq -r '.[0].retries')" = 0 ]
  [ -z "$(incident_of "$good")" ]
}

@test "variables of every engine type are read as text and type" {
  write_worker "$WORKER" <<'EOF'
copy() {
  local n
  for n in str lng dbl bool json date nul; do
    etc_set "${n}Text" "$(etc_var "$n")"
    etc_set "${n}Type" "$(etc_var_type "$n")"
  done
}
etc_subscribe "$TOPIC" copy
etc_run
EOF
  local id
  id="$(start_instance "$TOPIC" '{
    "str": {"value": "Ada", "type": "String"},
    "lng": {"value": 9007199254740993, "type": "Long"},
    "dbl": {"value": 0.25, "type": "Double"},
    "bool": {"value": false, "type": "Boolean"},
    "json": {"value": "{\"a\":[1,2]}", "type": "Json"},
    "date": {"value": "2026-12-15T10:00:00.000+0000", "type": "Date"},
    "nul": {"value": null, "type": "Null"}}')"
  start_worker "$WORKER"
  wait_until 60 instance_ended "$id"
  [ "$(end_event "$id")" = Done ]
  [ "$(hist_var "$id" strText)" = '{"value":"Ada","type":"String"}' ]
  [ "$(hist_var "$id" lngText)" = '{"value":"9007199254740993","type":"String"}' ]
  [ "$(hist_var "$id" dblText)" = '{"value":"0.25","type":"String"}' ]
  [ "$(hist_var "$id" boolText)" = '{"value":"false","type":"String"}' ]
  [ "$(hist_var "$id" jsonText)" = '{"value":"{\"a\":[1,2]}","type":"String"}' ]
  [ "$(hist_var "$id" dateText | jq -r .value)" = "2026-12-15T10:00:00.000+0000" ]
  [ "$(hist_var "$id" nulText)" = '{"value":"","type":"String"}' ]
  local pair
  for pair in str:String lng:Long dbl:Double bool:Boolean json:Json date:Date nul:Null; do
    [ "$(hist_var "$id" "${pair%%:*}Type" | jq -r .value)" = "${pair#*:}" ]
  done
}

# A String variable is limited by the engine (ACT_RU_VARIABLE.TEXT_ holds at most 4000 characters, an
# oversized value is answered with HTTP 500 at completion), so the large value is a Json variable.
@test "a handler sets a Json variable of 300000 characters" {
  write_worker "$WORKER" <<'EOF'
huge() { etc_set big "\"$(head -c 299998 /dev/zero | tr '\0' a)\"" Json; }
etc_subscribe "$TOPIC" huge
etc_run
EOF
  local id
  id="$(start_instance "$TOPIC")"
  start_worker "$WORKER"
  wait_until 60 instance_ended "$id"
  [ "$(end_event "$id")" = Done ]
  [ "$(hist_var "$id" big | jq -r '.type')" = Json ]
  [ "$(hist_var "$id" big | jq -r '.value | length')" = 300000 ]
}

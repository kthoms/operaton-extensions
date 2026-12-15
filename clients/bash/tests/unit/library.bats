#!/usr/bin/env bats
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
#
# Unit tests: no engine. etc_http is replaced by a stub that records every call to
# "$BATS_TEST_TMPDIR/calls" (one JSON line: method, path, body) and answers from $STUB_ANSWER.

# ETC_* variables are read by the sourced library; handler functions are called indirectly (SC2317 up to shellcheck 0.10, SC2329 from 0.11).
# shellcheck disable=SC2034,SC2317,SC2329,SC2030,SC2031

setup() {
  load ../helpers
  # shellcheck source=../../operaton-etc.sh
  source "$ETC_TEST_LIB"
  CALLS="$BATS_TEST_TMPDIR/calls"
  : >"$CALLS"
  STUB_ANSWER='{}'
  etc_http() {
    stub_record "$@" >>"$CALLS"
    printf '%s' "$STUB_ANSWER"
  }
  ETC_LOG_LEVEL=error
  etc__config
}

# stub_record METHOD PATH [BODY] - one JSON line for a call; BODY is JSON text or @FILE.
stub_record() {
  local body="${3:-}"
  if [ "${body:0:1}" = "@" ]; then body="$(cat "${body:1}")"; fi
  printf '%s' "$body" | jq -cRs --arg m "$1" --arg p "$2" '{method: $m, path: $p, body: (if . == "" then null else fromjson end)}'
}

# new_task JSON - writes a task file as fetchAndLock returns it and exports the handler context.
new_task() {
  ETC_TASK_DIR="$BATS_TEST_TMPDIR/task"
  mkdir -p "$ETC_TASK_DIR"
  ETC_TASK_FILE="$ETC_TASK_DIR/task.json"
  printf '%s\n' "$1" >"$ETC_TASK_FILE"
  ETC_TASK_ID="$(jq -r .id "$ETC_TASK_FILE")"
  export ETC_TASK_DIR ETC_TASK_FILE ETC_TASK_ID
}

TASK='{"id":"t1","topicName":"credit-check","businessKey":"order-7","retries":null,"suspended":false,
  "variables":{"amount":{"type":"Integer","value":1200,"valueInfo":{}},
               "name":{"type":"String","value":"Ada","valueInfo":{}},
               "doc":{"type":"Json","value":"{\"a\":[1,2]}","valueInfo":{}},
               "nothing":{"type":"Null","value":null,"valueInfo":{}}}}'

# --- typed values -----------------------------------------------------------------------------

@test "a value without a type stays a String, also when it looks like a number" {
  run etc_typed_value 007
  [ "$status" -eq 0 ]
  [ "$output" = '{"value":"007","type":"String"}' ]
}

@test "every supported type is written as the engine expects it" {
  [ "$(etc_typed_value true Boolean)" = '{"value":true,"type":"Boolean"}' ]
  [ "$(etc_typed_value -32768 Short)" = '{"value":-32768,"type":"Short"}' ]
  [ "$(etc_typed_value 2147483647 Integer)" = '{"value":2147483647,"type":"Integer"}' ]
  [ "$(etc_typed_value 1.5e3 Double)" = '{"value":1.5e3,"type":"Double"}' ]
  [ "$(etc_typed_value '' Null)" = '{"value":null,"type":"Null"}' ]
  [ "$(etc_typed_value '{"x":1}' Json)" = '{"value":"{\"x\":1}","type":"Json"}' ]
  [ "$(etc_typed_value 2026-12-15T10:00:00.000+0100 Date)" = '{"value":"2026-12-15T10:00:00.000+0100","type":"Date"}' ]
}

@test "a Long keeps all its digits (no floating point on the way)" {
  [ "$(etc_typed_value 9223372036854775807 Long)" = '{"value":9223372036854775807,"type":"Long"}' ]
  [ "$(etc_typed_value -9223372036854775808 Long)" = '{"value":-9223372036854775808,"type":"Long"}' ]
}

@test "integer ranges are checked at the exact boundaries" {
  etc_typed_value 32767 Short
  run etc_typed_value 32768 Short; [ "$status" -ne 0 ]
  run etc_typed_value -32769 Short; [ "$status" -ne 0 ]
  etc_typed_value -2147483648 Integer
  run etc_typed_value 2147483648 Integer; [ "$status" -ne 0 ]
  run etc_typed_value 9223372036854775808 Long; [ "$status" -ne 0 ]
  run etc_typed_value -9223372036854775809 Long; [ "$status" -ne 0 ]
  etc_typed_value 0 Integer
  etc_typed_value -1 Integer
}

@test "invalid values are rejected with the reason" {
  run etc_typed_value yes Boolean; [ "$status" -ne 0 ]; [[ "$output" == *"true or false"* ]]
  run etc_typed_value 1.0 Integer; [ "$status" -ne 0 ]
  run etc_typed_value 012 Integer; [ "$status" -ne 0 ]
  run etc_typed_value abc Double; [ "$status" -ne 0 ]
  run etc_typed_value '{' Json; [ "$status" -ne 0 ]; [[ "$output" == *"not valid JSON"* ]]
  run etc_typed_value 2026-12-15 Date; [ "$status" -ne 0 ]
  run etc_typed_value x Null; [ "$status" -ne 0 ]
  run etc_typed_value x Object; [ "$status" -ne 0 ]; [[ "$output" == *"unsupported variable type"* ]]
}

# --- configuration ----------------------------------------------------------------------------

@test "configuration errors are reported, not defaulted" {
  run bash -c 'source "$ETC_TEST_LIB"; ETC_MAX_TASKS=0 etc__config'
  [ "$status" -ne 0 ]; [[ "$output" == *"ETC_MAX_TASKS"* ]]
  run bash -c 'source "$ETC_TEST_LIB"; ETC_LOCK_DURATION=abc etc__config'
  [ "$status" -ne 0 ]; [[ "$output" == *"ETC_LOCK_DURATION"* ]]
  run bash -c 'source "$ETC_TEST_LIB"; ETC_USERNAME=u ETC_PASSWORD=p ETC_BEARER_TOKEN=t etc__config'
  [ "$status" -ne 0 ]; [[ "$output" == *"mutually exclusive"* ]]
  run bash -c 'source "$ETC_TEST_LIB"; unset ETC_PASSWORD; ETC_USERNAME=u etc__config'
  [ "$status" -ne 0 ]; [[ "$output" == *"ETC_PASSWORD"* ]]
  run bash -c 'source "$ETC_TEST_LIB"; ETC_LOG_LEVEL=loud etc__config'
  [ "$status" -ne 0 ]
}

@test "credentials go to curl through its config, never as arguments" {
  run bash -c 'source "$ETC_TEST_LIB"; ETC_USERNAME="de\"mo" ETC_PASSWORD="p\\w" etc__curl_config'
  [ "$output" = 'user = "de\"mo:p\\w"' ]
  run bash -c 'source "$ETC_TEST_LIB"; ETC_BEARER_TOKEN=abc etc__curl_config'
  [ "$output" = 'header = "Authorization: Bearer abc"' ]
  run bash -c 'source "$ETC_TEST_LIB"; ETC_BEARER_TOKEN_CMD="echo rotated" etc__curl_config'
  [ "$output" = 'header = "Authorization: Bearer rotated"' ]
  run bash -c 'source "$ETC_TEST_LIB"; ETC_BEARER_TOKEN_CMD="false" etc__curl_config'
  [ "$status" -ne 0 ]
}

@test "an older Bash is refused when the library is sourced" {
  run bash -c 'source <(sed "s/BASH_VERSINFO\[0\]}\" -lt 4/BASH_VERSINFO[0]}\" -lt 99/" "$ETC_TEST_LIB")'
  [ "$status" -ne 0 ]
  [[ "$output" == *"Bash 4.3 or newer is required"* ]]
}

# --- subscriptions and the fetch request --------------------------------------------------------

@test "subscription options become the fetch-and-lock topic" {
  h() { :; }
  etc_subscribe orders h --vars a,b --business-key K --process-definition-keys p1,p2 \
    --tenant-id T --process-variable region=eu --process-variable tier=gold --lock-duration 5000 \
    --local-vars --deserialize-values --include-extension-properties
  ETC_ASYNC_RESPONSE_TIMEOUT=20000
  run etc__fetch_body 3
  [ "$status" -eq 0 ]
  [ "$(jq -c . <<<"$output")" = "$(jq -cn --arg w "$ETC_WORKER_ID" '{workerId: $w, maxTasks: 3, usePriority: false,
    topics: [{lockDuration: 5000, topicName: "orders", variables: ["a","b"], businessKey: "K",
      processDefinitionKeyIn: ["p1","p2"], tenantIdIn: ["T"], localVariables: true, deserializeValues: true,
      includeExtensionProperties: true, processVariables: {region: "eu", tier: "gold"}}],
    asyncResponseTimeout: 20000}')" ]
}

@test "long polling is left out of the request when disabled" {
  h() { :; }
  etc_subscribe a h
  ETC_ASYNC_RESPONSE_TIMEOUT=-1
  [ "$(etc__fetch_body 1 | jq 'has("asyncResponseTimeout")')" = false ]
  [ "$(etc__fetch_body 1 | jq '.topics[0].lockDuration')" = "$ETC_LOCK_DURATION" ]
}

@test "wrong subscriptions fail loudly" {
  h() { :; }
  run etc_subscribe t no-such-handler; [ "$status" -ne 0 ]; [[ "$output" == *"neither a Bash function nor an executable"* ]]
  run etc_subscribe t h --unknown x; [ "$status" -ne 0 ]; [[ "$output" == *"unknown option"* ]]
  run etc_subscribe t h --retries 0; [ "$status" -ne 0 ]
  run etc_subscribe t h --process-variable novalue; [ "$status" -ne 0 ]
  run etc_subscribe t h --lock-duration; [ "$status" -ne 0 ]; [[ "$output" == *"needs a value"* ]]
  etc_subscribe t h
  run etc_subscribe t h; [ "$status" -ne 0 ]; [[ "$output" == *"already subscribed"* ]]
  run bash -c 'source "$ETC_TEST_LIB"; etc_run'; [ "$status" -ne 0 ]; [[ "$output" == *"no subscriptions"* ]]
}

# --- handler API --------------------------------------------------------------------------------

@test "handlers read task fields and variables" {
  new_task "$TASK"
  [ "$(etc_task businessKey)" = order-7 ]
  [ "$(etc_task suspended)" = false ]
  [ "$(etc_task retries)" = "" ]
  [ "$(etc_var amount)" = 1200 ]
  [ "$(etc_var_type amount)" = Integer ]
  [ "$(etc_var name)" = Ada ]
  [ "$(etc_var doc | jq -c .a)" = '[1,2]' ]
  [ "$(etc_var nothing)" = "" ]
  etc_has_var name
  run etc_has_var other
  [ "$status" -ne 0 ]
}

@test "reading a variable the task does not carry is an error naming the fetched ones" {
  new_task "$TASK"
  run etc_var missing
  [ "$status" -ne 0 ]
  [[ "$output" == *"no variable 'missing'"* ]]
  [[ "$output" == *"amount"* ]]
}

@test "the handler API refuses to work outside a handler" {
  unset ETC_TASK_FILE
  run etc_var amount; [ "$status" -ne 0 ]; [[ "$output" == *"only be called from a handler"* ]]
  run etc_set a b; [ "$status" -ne 0 ]
}

@test "a second outcome is refused" {
  new_task "$TASK"
  ( etc_unlock )
  run etc_bpmn_error X; [ "$status" -ne 0 ]; [[ "$output" == *"already has an outcome"* ]]
}

# --- outcome reporting --------------------------------------------------------------------------

# run_handler HANDLER [SUBSCRIBE OPTIONS] - runs etc__run_task for $TASK with HANDLER.
run_handler() {
  local handler="$1"; shift
  etc_subscribe credit-check "$handler" "$@"
  new_task "$TASK"
  ETC_AUTO_EXTEND_LOCK=false
  etc__run_task "$ETC_TASK_FILE"
}

@test "exit 0 completes with the variables set, the last value of a name winning" {
  h() { etc_set approved true Boolean; etc_set score 1 Integer; etc_set score 710 Integer; etc_set_local note hi; }
  run_handler h
  [ "$(jq -c 'select(.path == "/external-task/t1/complete") | .body' "$CALLS")" = \
    "$(jq -cn --arg w "$ETC_WORKER_ID" '{workerId: $w, variables: {approved: {value: true, type: "Boolean"}, score: {value: 710, type: "Integer"}}, localVariables: {note: {value: "hi", type: "String"}}}')" ]
}

@test "etc_bpmn_error raises the BPMN error with code, message and variables" {
  h() { etc_set reason low; etc_bpmn_error REJECTED "score too low"; echo "not reached" >&2; exit 3; }
  run_handler h
  local body
  body="$(jq -c 'select(.path == "/external-task/t1/bpmnError") | .body' "$CALLS")"
  [ "$(jq -r .errorCode <<<"$body")" = REJECTED ]
  [ "$(jq -r .errorMessage <<<"$body")" = "score too low" ]
  [ "$(jq -c .variables <<<"$body")" = '{"reason":{"value":"low","type":"String"}}' ]
}

@test "a failing handler reports a failure with its stderr and counts the retries down" {
  h() { echo "connection refused" >&2; exit 7; }
  run_handler h --retries 3 --retry-timeout 1500
  local body
  body="$(jq -c 'select(.path == "/external-task/t1/failure") | .body' "$CALLS")"
  [ "$(jq -r .errorMessage <<<"$body")" = "handler h exited with status 7" ]
  [[ "$(jq -r .errorDetails <<<"$body")" == *"connection refused"* ]]
  [ "$(jq -r .retries <<<"$body")" = 2 ]
  [ "$(jq -r .retryTimeout <<<"$body")" = 1500 ]
}

@test "the retry counter continues from the engine's value and stops at zero" {
  for case in "2:1" "1:0" "0:0"; do
    printf '%s' "$TASK" | jq --argjson r "${case%%:*}" '.retries = $r' >"$BATS_TEST_TMPDIR/t.json"
    [ "$(etc__next_retries "$BATS_TEST_TMPDIR/t.json" 3)" = "${case#*:}" ]
  done
  printf '%s' "$TASK" >"$BATS_TEST_TMPDIR/t.json"
  [ "$(etc__next_retries "$BATS_TEST_TMPDIR/t.json" 1)" = 0 ]
}

@test "set -e in a handler turns an unexpected error into a failure" {
  h() { set -e; false; etc_set never reached; }
  run_handler h
  [ "$(jq -r 'select(.path == "/external-task/t1/failure") | .body.retries' "$CALLS")" = 2 ]
  [ "$(grep -c complete "$CALLS")" = 0 ]
}

@test "etc_fail reports the given message, details, retries and retry timeout" {
  h() { etc_fail "service down" "503 from scoring" 0 2000; }
  run_handler h
  [ "$(jq -c 'select(.path == "/external-task/t1/failure") | .body | {errorMessage, errorDetails, retries, retryTimeout}' "$CALLS")" = \
    '{"errorMessage":"service down","errorDetails":"503 from scoring","retries":0,"retryTimeout":2000}' ]
}

@test "etc_unlock unlocks the task" {
  h() { etc_unlock; }
  run_handler h
  [ "$(jq -r .path "$CALLS")" = /external-task/t1/unlock ]
}

@test "an invalid etc_set fails the handler instead of completing without the variable" {
  h() { etc_set amount twelve Integer; }
  run_handler h
  [ "$(grep -c '/failure' "$CALLS")" = 1 ]
  [ "$(grep -c '/complete' "$CALLS")" = 0 ]
}

@test "an executable handler gets the task on stdin and the library through ETC_LIB" {
  cat >"$BATS_TEST_TMPDIR/handler.sh" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
source "$ETC_LIB"
[ "$(jq -r .id)" = t1 ]
etc_set greeting "hello $(etc_var name)"
EOF
  chmod +x "$BATS_TEST_TMPDIR/handler.sh"
  run_handler "$BATS_TEST_TMPDIR/handler.sh"
  [ "$(jq -r 'select(.path == "/external-task/t1/complete") | .body.variables.greeting.value' "$CALLS")" = "hello Ada" ]
}

@test "a task whose outcome cannot be reported makes the task job fail" {
  etc_http() { echo "HTTP 500" >&2; return 1; }
  h() { :; }
  run run_handler h
  [ "$status" -ne 0 ]
}

@test "a handler API error fails the task even when the handler ignores it and exits 0" {
  h() { set +e; etc_set amount twelve Integer; x="$(etc_var missing)"; echo "$x" >/dev/null; return 0; }
  run_handler h
  local body
  body="$(jq -c 'select(.path == "/external-task/t1/failure") | .body' "$CALLS")"
  [[ "$(jq -r .errorMessage <<<"$body")" == "handler error: etc_set: variable 'amount' not set: Integer value must be an integer, got 'twelve'" ]]
  [[ "$(jq -r .errorDetails <<<"$body")" == *"no variable 'missing'"* ]]
  [ "$(grep -c '/complete' "$CALLS")" = 0 ]
}

@test "an outcome set explicitly wins over a recorded handler API error" {
  h() { set +e; etc_set n x Integer; etc_bpmn_error REJECTED; }
  run_handler h
  [ "$(jq -r .path "$CALLS")" = /external-task/t1/bpmnError ]
}

@test "the lock renewal does not hold the outcome back after the handler ends" {
  h() { :; }
  etc_subscribe credit-check h --lock-duration 60000
  new_task "$TASK"
  ETC_AUTO_EXTEND_LOCK=true
  local start=$SECONDS
  etc__run_task "$ETC_TASK_FILE"
  [ $((SECONDS - start)) -lt 5 ]
  [ "$(jq -r .path "$CALLS")" = /external-task/t1/complete ]
}

# --- the worker loop against a fake engine -------------------------------------------------------

# fake_engine - replaces etc_http: fetchAndLock answers from the files $QUEUE/1, $QUEUE/2, ... in
# turn ("fail" makes that call fail like an unreachable engine), then with an empty list after a
# short pause; every other call is recorded in $CALLS.
fake_engine() {
  QUEUE="$BATS_TEST_TMPDIR/queue"
  mkdir -p "$QUEUE"
  echo 0 >"$QUEUE/next"
  etc_http() {
    if [ "$2" = /external-task/fetchAndLock ]; then
      local n
      n=$(($(cat "$QUEUE/next") + 1)); echo "$n" >"$QUEUE/next"
      local b="$3"
      if [ "${b:0:1}" = "@" ]; then b="$(cat "${b:1}")"; fi
      jq -c '{maxTasks}' <<<"$b" >>"$BATS_TEST_TMPDIR/fetches"
      if [ ! -f "$QUEUE/$n" ]; then sleep 0.2; echo '[]'; return 0; fi
      if [ "$(cat "$QUEUE/$n")" = fail ]; then return 1; fi
      cat "$QUEUE/$n"
      return 0
    fi
    stub_record "$@" >>"$CALLS"
  }
}

calls_matching() { grep -c "$1" "$CALLS" 2>/dev/null || true; }

@test "etc_run backs off after a failed fetch, handles tasks within ETC_MAX_TASKS and stops on TERM" {
  fake_engine
  echo fail >"$QUEUE/1"
  printf '[{"id":"a","topicName":"t","retries":null,"variables":{}},{"id":"b","topicName":"t","retries":null,"variables":{}}]' >"$QUEUE/2"
  printf '[{"id":"c","topicName":"t","retries":null,"variables":{}}]' >"$QUEUE/3"
  h() { sleep 0.3; etc_set finished true Boolean; }
  etc_subscribe t h
  export ETC_MAX_TASKS=2 ETC_BACKOFF_INITIAL=100 ETC_BACKOFF_MAX=200 ETC_AUTO_EXTEND_LOCK=false ETC_LOG_LEVEL=info
  etc_run 2>"$BATS_TEST_TMPDIR/worker.log" &
  local worker=$!
  local deadline=$((SECONDS + 20))
  until [ "$(calls_matching '/complete')" -eq 3 ] || [ "$SECONDS" -ge "$deadline" ]; do sleep 0.1; done
  kill -TERM "$worker"
  local rc=0
  wait "$worker" || rc=$?
  [ "$rc" -eq 0 ]
  [ "$(calls_matching '/external-task/a/complete')" -eq 1 ]
  [ "$(calls_matching '/external-task/b/complete')" -eq 1 ]
  [ "$(calls_matching '/external-task/c/complete')" -eq 1 ]
  grep -q "fetchAndLock failed (1 in a row)" "$BATS_TEST_TMPDIR/worker.log"
  # never more tasks requested than free slots: 2 at first, then only what the running tasks left
  [ "$(jq -s 'map(.maxTasks) | max' "$BATS_TEST_TMPDIR/fetches")" -le 2 ]
  grep -q "stopped" "$BATS_TEST_TMPDIR/worker.log"
}

@test "TERM during a running handler lets it finish and report before etc_run returns" {
  fake_engine
  printf '[{"id":"slow","topicName":"t","retries":null,"variables":{}}]' >"$QUEUE/1"
  h() { touch "$BATS_TEST_TMPDIR/started"; sleep 1; }
  etc_subscribe t h
  export ETC_AUTO_EXTEND_LOCK=false ETC_LOG_LEVEL=info
  etc_run 2>"$BATS_TEST_TMPDIR/worker.log" &
  local worker=$!
  local deadline=$((SECONDS + 20))
  until [ -f "$BATS_TEST_TMPDIR/started" ] || [ "$SECONDS" -ge "$deadline" ]; do sleep 0.1; done
  kill -TERM "$worker"
  local rc=0
  wait "$worker" || rc=$?
  [ "$rc" -eq 0 ]
  [ "$(calls_matching '/external-task/slow/complete')" -eq 1 ]
}

@test "a handler still running after ETC_SHUTDOWN_TIMEOUT is abandoned and etc_run returns 1" {
  fake_engine
  printf '[{"id":"stuck","topicName":"t","retries":null,"variables":{}}]' >"$QUEUE/1"
  h() { touch "$BATS_TEST_TMPDIR/started"; sleep 30; }
  etc_subscribe t h
  export ETC_AUTO_EXTEND_LOCK=false ETC_SHUTDOWN_TIMEOUT=500 ETC_LOG_LEVEL=info
  etc_run 2>"$BATS_TEST_TMPDIR/worker.log" &
  local worker=$!
  local deadline=$((SECONDS + 20))
  until [ -f "$BATS_TEST_TMPDIR/started" ] || [ "$SECONDS" -ge "$deadline" ]; do sleep 0.1; done
  local start=$SECONDS
  kill -TERM "$worker"
  local rc=0
  wait "$worker" || rc=$?
  [ "$rc" -eq 1 ]
  [ $((SECONDS - start)) -lt 10 ]
  grep -q "still running after 500 ms" "$BATS_TEST_TMPDIR/worker.log"
  [ "$(calls_matching '/external-task/stuck/complete')" -eq 0 ]
}

# --- helpers for the tests below ----------------------------------------------------------------

teardown() {
  # nothing a test started may outlive it
  pkill -f 'sleep 300[.]4[0-9][0-9][0-9]' 2>/dev/null || true
  if [ -n "${TEST_WORKER:-}" ]; then kill -KILL "$TEST_WORKER" 2>/dev/null || true; fi
}

# wait_running REGEX / wait_gone REGEX - poll (5 s deadline) until a process matching REGEX exists / is gone.
wait_running() {
  local deadline=$((SECONDS + 10))
  until pgrep -f "$1" >/dev/null; do
    [ "$SECONDS" -lt "$deadline" ] || { echo "timed out waiting for a process matching: $1" >&2; return 1; }
    sleep 0.1
  done
}
wait_gone() {
  local deadline=$((SECONDS + 5))
  while pgrep -f "$1" >/dev/null; do
    [ "$SECONDS" -lt "$deadline" ] || { echo "a process matching '$1' is still running" >&2; return 1; }
    sleep 0.1
  done
}

# refute_in FILE STRING - fails when STRING occurs in FILE.
refute_in() {
  if grep -qF -- "$2" "$1"; then echo "unexpected '$2' in $1:" >&2; cat "$1" >&2; return 1; fi
}

# reset_subscriptions - forgets every etc_subscribe (to subscribe again in the same test).
reset_subscriptions() {
  ETC__HANDLERS=(); ETC__TOPICS=(); ETC__RETRIES=(); ETC__RETRY_TIMEOUTS=(); ETC__TOPIC_ORDER=()
}

# use_fake_curl - puts a fake curl first on PATH and switches back to the library's own etc_http.
# The fake records its arguments to $FAKE/argv (one per line), its standard input to $FAKE/stdin and
# the file of --data-binary @FILE to $FAKE/data; it answers from $FAKE/status, $FAKE/body (a file),
# $FAKE/bytes (a body of that many bytes) and exits with $FAKE/exit when that file exists.
use_fake_curl() {
  FAKE="$BATS_TEST_TMPDIR/curl"
  mkdir -p "$FAKE" "$BATS_TEST_TMPDIR/bin"
  cat >"$BATS_TEST_TMPDIR/bin/curl" <<'EOF'
#!/usr/bin/env bash
d="$(cd "$(dirname "$0")/../curl" && pwd)"
printf '%s\n' "$@" >"$d/argv"
cat >"$d/stdin"
out="" prev="" data=""
for a in "$@"; do
  [ "$prev" = -o ] && out="$a"
  [ "$prev" = --data-binary ] && data="$a"
  prev="$a"
done
case "$data" in @*) cp "${data:1}" "$d/data" ;; esac
[ ! -f "$d/exit" ] || exit "$(cat "$d/exit")"
if [ -f "$d/bytes" ]; then head -c "$(cat "$d/bytes")" /dev/zero | tr '\0' x >"$out"
elif [ -f "$d/body" ]; then cp "$d/body" "$out"; fi
printf '%s' "$(cat "$d/status")"
EOF
  chmod +x "$BATS_TEST_TMPDIR/bin/curl"
  PATH="$BATS_TEST_TMPDIR/bin:$PATH"
  export TMPDIR="$BATS_TEST_TMPDIR"
  unset -f etc_http
  # shellcheck source=../../operaton-etc.sh
  source "$ETC_TEST_LIB"
  echo 200 >"$FAKE/status"
}

# the argument after --data-binary in the recorded curl command line
curl_data_arg() { awk 'p { print; exit } $0 == "--data-binary" { p = 1 }' "$FAKE/argv"; }

# --- etc_http against a fake curl -----------------------------------------------------------------

@test "etc_http passes basic credentials to curl on stdin only" {
  use_fake_curl
  echo '{"ok":true}' >"$FAKE/body"
  ETC_USERNAME=u ETC_PASSWORD=s3cr3t
  run etc_http GET /version
  [ "$status" -eq 0 ]
  [ "$output" = '{"ok":true}' ]
  refute_in "$FAKE/argv" s3cr3t
  grep -qxF 'user = "u:s3cr3t"' "$FAKE/stdin"
  grep -qxF -e '-K' "$FAKE/argv"
}

@test "etc_http passes a bearer token to curl on stdin only" {
  use_fake_curl
  echo '{}' >"$FAKE/body"
  ETC_BEARER_TOKEN=t0k3n
  run etc_http GET /version
  [ "$status" -eq 0 ]
  refute_in "$FAKE/argv" t0k3n
  grep -qxF 'header = "Authorization: Bearer t0k3n"' "$FAKE/stdin"
}

@test "etc_http sends a JSON body and an @FILE body to curl as a file, never as an argument" {
  use_fake_curl
  echo '{}' >"$FAKE/body"
  run etc_http POST /x '{"secretjson":1}'
  [ "$status" -eq 0 ]
  refute_in "$FAKE/argv" secretjson
  [[ "$(curl_data_arg)" == @* ]]
  [ "$(cat "$FAKE/data")" = '{"secretjson":1}' ]
  rm -f "$FAKE/data"
  printf '%s' '{"fromfile":true}' >"$BATS_TEST_TMPDIR/body.json"
  run etc_http POST /x "@$BATS_TEST_TMPDIR/body.json"
  [ "$status" -eq 0 ]
  [ "$(curl_data_arg)" = "@$BATS_TEST_TMPDIR/body.json" ]
  [ "$(cat "$FAKE/data")" = '{"fromfile":true}' ]
  refute_in "$FAKE/argv" fromfile
}

@test "etc_http logs the engine's message of a 404 and returns 1" {
  use_fake_curl
  echo 404 >"$FAKE/status"
  echo '{"message":"x"}' >"$FAKE/body"
  run etc_http GET /external-task/nope
  [ "$status" -eq 1 ]
  [[ "$output" == *"HTTP 404: x"* ]]
}

@test "etc_http logs the first bytes of a non-JSON error body" {
  use_fake_curl
  echo 500 >"$FAKE/status"
  { printf 'a%.0s' $(seq 1 500); printf 'Z%.0s' $(seq 1 100); } >"$FAKE/body"
  run etc_http GET /x
  [ "$status" -eq 1 ]
  [[ "$output" == *"HTTP 500: aaaa"* ]]
  [[ "$output" != *ZZZ* ]]
}

@test "etc_http returns 1 and logs the exit status when curl fails" {
  use_fake_curl
  echo 7 >"$FAKE/exit"
  run etc_http GET /x
  [ "$status" -eq 1 ]
  [[ "$output" == *"curl exit 7"* ]]
}

@test "etc_http refuses an answer larger than ETC_MAX_RESPONSE_BYTES" {
  use_fake_curl
  echo 2000 >"$FAKE/bytes"
  ETC_MAX_RESPONSE_BYTES=1000
  run etc_http GET /big
  [ "$status" -eq 1 ]
  [[ "$output" == *"larger than ETC_MAX_RESPONSE_BYTES"* ]]
  ETC_MAX_RESPONSE_BYTES=2000
  run etc_http GET /big
  [ "$status" -eq 0 ]
  [ "${#output}" -eq 2000 ]
}

# --- credentials, URL segments, configuration ---------------------------------------------------

@test "a password or token with a line break is refused and nothing is printed" {
  local out rc=0
  out="$(ETC_USERNAME=u ETC_PASSWORD=$'a\nuser = "evil"' etc__curl_config 2>/dev/null)" || rc=$?
  [ "$rc" -eq 1 ]; [ -z "$out" ]
  rc=0; out="$(ETC_USERNAME=u ETC_PASSWORD=$'a\rb' etc__curl_config 2>/dev/null)" || rc=$?
  [ "$rc" -eq 1 ]; [ -z "$out" ]
  rc=0; out="$(ETC_BEARER_TOKEN=$'tok\nheader = "X: y"' etc__curl_config 2>/dev/null)" || rc=$?
  [ "$rc" -eq 1 ]; [ -z "$out" ]
  rc=0; out="$(ETC_BEARER_TOKEN_CMD="printf 'a\nb'" etc__curl_config 2>/dev/null)" || rc=$?
  [ "$rc" -eq 1 ]; [ -z "$out" ]
}

@test "etc__curl_config writes no secret to stderr under set -x and restores tracing" {
  run bash -c 'source "$ETC_TEST_LIB"; ETC_USERNAME=u; ETC_PASSWORD=s3cr3t; set -x; etc__curl_config >/dev/null; [[ $- == *x* ]] && echo XTRACE_RESTORED' 2>&1
  [ "$status" -eq 0 ]
  [[ "$output" == *etc__curl_config* ]]
  [[ "$output" != *s3cr3t* ]]
  grep -qx XTRACE_RESTORED <<<"$output"
  run bash -c 'source "$ETC_TEST_LIB"; ETC_BEARER_TOKEN=t0k3n; set -x; etc__curl_config >/dev/null' 2>&1
  [ "$status" -eq 0 ]
  [[ "$output" != *t0k3n* ]]
}

@test "etc__uri_segment encodes one path segment and refuses empty, dot and dot-dot" {
  [ "$(etc__uri_segment 'a/b c')" = 'a%2Fb%20c' ]
  run etc__uri_segment ""; [ "$status" -ne 0 ]
  run etc__uri_segment .; [ "$status" -ne 0 ]
  run etc__uri_segment ..; [ "$status" -ne 0 ]
}

@test "a task whose id is .. is not run and no HTTP call is made" {
  h() { touch "$BATS_TEST_TMPDIR/handled"; }
  etc_subscribe credit-check h
  new_task '{"id":"..","topicName":"credit-check","retries":null,"variables":{}}'
  run etc__run_task "$ETC_TASK_FILE"
  [ "$status" -ne 0 ]
  [[ "$output" == *"not usable in a URL"* ]]
  [ ! -s "$CALLS" ]
  [ ! -e "$BATS_TEST_TMPDIR/handled" ]
}

@test "a task of a topic without handler is unlocked and etc__run_task returns 1" {
  h() { touch "$BATS_TEST_TMPDIR/handled"; }
  etc_subscribe t h
  new_task '{"id":"x1","topicName":"other","retries":null,"variables":{}}'
  run etc__run_task "$ETC_TASK_FILE"
  [ "$status" -eq 1 ]
  [[ "$output" == *"no handler for topic 'other'"* ]]
  [ "$(jq -r .path "$CALLS")" = /external-task/x1/unlock ]
  [ ! -e "$BATS_TEST_TMPDIR/handled" ]
}

@test "numbers with leading zeros, a backoff maximum below the initial value and no long polling are handled" {
  run bash -c 'source "$ETC_TEST_LIB"; ETC_MAX_TASKS=08 etc__config'
  [ "$status" -ne 0 ]; [[ "$output" == *"ETC_MAX_TASKS"*"leading zeros"* ]]
  run bash -c 'source "$ETC_TEST_LIB"; ETC_LOCK_DURATION=010 etc__config'
  [ "$status" -ne 0 ]; [[ "$output" == *"ETC_LOCK_DURATION"*"leading zeros"* ]]
  run bash -c 'source "$ETC_TEST_LIB"; ETC_BACKOFF_INITIAL=200 ETC_BACKOFF_MAX=100 etc__config'
  [ "$status" -ne 0 ]; [[ "$output" == *"ETC_BACKOFF_MAX"*"below"*"ETC_BACKOFF_INITIAL"* ]]
  h() { :; }
  etc_subscribe a h
  ETC_ASYNC_RESPONSE_TIMEOUT=0
  etc__config
  [ "$(etc__fetch_body 1 | jq 'has("asyncResponseTimeout")')" = false ]
}

@test "jq older than 1.7 is refused" {
  local real_jq
  real_jq="$(command -v jq)"
  mkdir -p "$BATS_TEST_TMPDIR/bin"
  cat >"$BATS_TEST_TMPDIR/bin/jq" <<EOF
#!/usr/bin/env bash
if [ "\${1:-}" = --version ]; then echo jq-1.6; exit 0; fi
exec "$real_jq" "\$@"
EOF
  chmod +x "$BATS_TEST_TMPDIR/bin/jq"
  PATH="$BATS_TEST_TMPDIR/bin:$PATH"
  run etc__config
  [ "$status" -ne 0 ]
  [[ "$output" == *"jq 1.7 or newer is required"* ]]
}

# --- typed values and variables -------------------------------------------------------------------

@test "etc_var_json prints the typed value of a variable" {
  new_task "$TASK"
  [ "$(etc_var_json amount | jq -S -c .)" = "$(jq -S -c . <<<'{"type":"Integer","value":1200,"valueInfo":{}}')" ]
}

@test "Json values null, false, 0, a string and an empty array are accepted, an empty value is not" {
  local v out
  for v in null false 0 '"x"' '[]'; do
    out="$(etc_typed_value "$v" Json)"
    [ "$(jq -r .value <<<"$out")" = "$v" ]
    [ "$(jq -r .type <<<"$out")" = Json ]
  done
  run etc_typed_value '' Json
  [ "$status" -ne 0 ]
  [[ "$output" == *"not valid JSON"* ]]
}

@test "a String variable of 300000 characters is completed without passing through argv" {
  BIG="$(head -c 300000 /dev/zero | tr '\0' x)"
  h() { etc_set big "$BIG"; }
  run_handler h
  [ "$(jq -r 'select(.path == "/external-task/t1/complete") | .body.variables.big.value | length' "$CALLS")" = 300000 ]
  [ "$(grep -c '/failure' "$CALLS")" = 0 ]
}

# --- outcome reporting ------------------------------------------------------------------------------

@test "a handler that writes its own invalid outcome file leads to a failure report" {
  h() { echo garbage >"$ETC_TASK_DIR/outcome"; }
  run_handler h
  local body
  body="$(jq -c 'select(.path == "/external-task/t1/failure") | .body' "$CALLS")"
  [ "$(jq -r .errorMessage <<<"$body")" = "handler wrote an invalid outcome" ]
  [[ "$(jq -r .errorDetails <<<"$body")" == *garbage* ]]
  [ "$(grep -c '/complete' "$CALLS")" = 0 ]
}

@test "a report that fails twice is retried and the third attempt succeeds" {
  etc_http() {
    stub_record "$@" >>"$CALLS"
    if [[ "$2" == */complete ]]; then [ "$(grep -c '/complete' "$CALLS")" -ge 3 ]; fi
  }
  h() { :; }
  run_handler h
  [ "$(calls_matching '/external-task/t1/complete')" -eq 3 ]
}

@test "a report that always fails is tried ETC_REPORT_ATTEMPTS times and logged" {
  etc_http() { stub_record "$@" >>"$CALLS"; return 1; }
  h() { :; }
  ETC_REPORT_ATTEMPTS=2
  run run_handler h
  [ "$status" -eq 1 ]
  [[ "$output" == *"not reported after 2 attempt(s)"* ]]
  [ "$(calls_matching '/external-task/t1/complete')" -eq 2 ]
}

@test "the task's folder is removed after completion, after a failure and after a failed report" {
  h() { :; }
  run_handler h
  [ ! -d "$BATS_TEST_TMPDIR/task" ]
  reset_subscriptions
  h() { echo boom >&2; exit 3; }
  run_handler h
  [ ! -d "$BATS_TEST_TMPDIR/task" ]
  [ "$(calls_matching '/external-task/t1/failure')" -eq 1 ]
  reset_subscriptions
  etc_http() { return 1; }
  ETC_REPORT_ATTEMPTS=1
  run run_handler h
  [ "$status" -ne 0 ]
  [ ! -d "$BATS_TEST_TMPDIR/task" ]
}

@test "an executable handler sees the credentials only with ETC_HANDLER_CREDENTIALS=true" {
  cat >"$BATS_TEST_TMPDIR/handler.sh" <<'EOF'
#!/usr/bin/env bash
printf '%s' "${ETC_PASSWORD-unset}" >"$(dirname "$ETC_TASK_DIR")/seen"
EOF
  chmod +x "$BATS_TEST_TMPDIR/handler.sh"
  unset ETC_USERNAME ETC_PASSWORD
  ETC_USERNAME=u
  ETC_PASSWORD=p
  run_handler "$BATS_TEST_TMPDIR/handler.sh"
  [ "$(cat "$BATS_TEST_TMPDIR/seen")" = unset ]
  rm -f "$BATS_TEST_TMPDIR/seen"
  reset_subscriptions
  ETC_HANDLER_CREDENTIALS=true
  run_handler "$BATS_TEST_TMPDIR/handler.sh"
  [ "$(cat "$BATS_TEST_TMPDIR/seen")" = p ]
}

# --- the worker loop: failed reports, stopping, traps ------------------------------------------------

@test "with ETC_MAX_TASKS=1 each task whose report fails is logged once with its id" {
  fake_engine
  stub_record() {
    local body="${3:-}"
    if [ "${body:0:1}" = "@" ]; then body="$(cat "${body:1}")"; fi
    printf '%s' "$body" | jq -cRs --arg m "$1" --arg p "$2" '{method: $m, path: $p, body: (if . == "" then null else fromjson end)}'
    [[ "$2" != */complete ]]
  }
  printf '[{"id":"a","topicName":"t","retries":null,"variables":{}}]' >"$QUEUE/1"
  printf '[{"id":"b","topicName":"t","retries":null,"variables":{}}]' >"$QUEUE/2"
  h() { :; }
  etc_subscribe t h
  export ETC_MAX_TASKS=1 ETC_REPORT_ATTEMPTS=1 ETC_AUTO_EXTEND_LOCK=false ETC_LOG_LEVEL=info
  etc_run 2>"$BATS_TEST_TMPDIR/worker.log" &
  TEST_WORKER=$!
  local deadline=$((SECONDS + 20))
  until { grep -q 'task a: its outcome was not reported' "$BATS_TEST_TMPDIR/worker.log" &&
    grep -q 'task b: its outcome was not reported' "$BATS_TEST_TMPDIR/worker.log"; } || [ "$SECONDS" -ge "$deadline" ]; do sleep 0.1; done
  kill -TERM "$TEST_WORKER"
  local rc=0
  wait "$TEST_WORKER" || rc=$?
  TEST_WORKER=""
  [ "$rc" -eq 0 ]
  [ "$(grep -c 'task a: its outcome was not reported' "$BATS_TEST_TMPDIR/worker.log")" -eq 1 ]
  [ "$(grep -c 'task b: its outcome was not reported' "$BATS_TEST_TMPDIR/worker.log")" -eq 1 ]
  [ "$(grep -c 'ended without a result' "$BATS_TEST_TMPDIR/worker.log" || true)" -eq 0 ]
  [ "$(calls_matching '/external-task/a/complete')" -eq 1 ]
  [ "$(calls_matching '/external-task/b/complete')" -eq 1 ]
}

@test "TERM while a fetch is in flight ends etc_run at once and leaves no process behind" {
  etc_http() { sleep 300.4242; }
  h() { :; }
  etc_subscribe t h
  export ETC_LOG_LEVEL=error
  etc_run 2>"$BATS_TEST_TMPDIR/worker.log" &
  TEST_WORKER=$!
  wait_running 'sleep 300[.]4242'
  local start=$SECONDS rc=0
  kill -TERM "$TEST_WORKER"
  wait "$TEST_WORKER" || rc=$?
  TEST_WORKER=""
  [ "$rc" -eq 0 ]
  [ $((SECONDS - start)) -lt 5 ]
  wait_gone 'sleep 300[.]4242'
}

@test "an abandoned handler, its child and grandchild are killed and its task is unlocked" {
  fake_engine
  printf '[{"id":"stuck2","topicName":"t","retries":null,"variables":{}}]' >"$QUEUE/1"
  h() { touch "$BATS_TEST_TMPDIR/started"; sleep 300.4343 & sleep 300.4343; }
  etc_subscribe t h
  export ETC_AUTO_EXTEND_LOCK=false ETC_SHUTDOWN_TIMEOUT=500 ETC_LOG_LEVEL=error
  etc_run 2>"$BATS_TEST_TMPDIR/worker.log" &
  TEST_WORKER=$!
  local deadline=$((SECONDS + 20))
  until [ -f "$BATS_TEST_TMPDIR/started" ] || [ "$SECONDS" -ge "$deadline" ]; do sleep 0.1; done
  wait_running 'sleep 300[.]4343'
  kill -TERM "$TEST_WORKER"
  local rc=0
  wait "$TEST_WORKER" || rc=$?
  TEST_WORKER=""
  [ "$rc" -eq 1 ]
  wait_gone 'sleep 300[.]4343'
  [ "$(calls_matching '/external-task/stuck2/unlock')" -eq 1 ]
  [ "$(calls_matching '/external-task/stuck2/complete')" -eq 0 ]
}

@test "a task fetched just as the worker is told to stop is unlocked and never handled" {
  PIDFILE="$BATS_TEST_TMPDIR/worker.pid"
  etc_http() {
    if [ "$2" = /external-task/fetchAndLock ]; then
      if [ -f "$BATS_TEST_TMPDIR/fetched" ]; then sleep 0.2; echo '[]'; return 0; fi
      touch "$BATS_TEST_TMPDIR/fetched"
      local deadline=$((SECONDS + 10))
      until [ -s "$PIDFILE" ] || [ "$SECONDS" -ge "$deadline" ]; do sleep 0.05; done
      # the answer is complete before the worker is told to stop
      printf '[{"id":"late","topicName":"t","retries":null,"variables":{}}]'
      kill -TERM "$(cat "$PIDFILE")"
      return 0
    fi
    stub_record "$@" >>"$CALLS"
  }
  h() { touch "$BATS_TEST_TMPDIR/handled"; }
  etc_subscribe t h
  export ETC_AUTO_EXTEND_LOCK=false ETC_LOG_LEVEL=error
  etc_run 2>"$BATS_TEST_TMPDIR/worker.log" &
  TEST_WORKER=$!
  echo "$TEST_WORKER" >"$PIDFILE"
  local rc=0
  wait "$TEST_WORKER" || rc=$?
  TEST_WORKER=""
  [ "$rc" -eq 0 ]
  [ "$(calls_matching '/external-task/late/unlock')" -eq 1 ]
  [ ! -e "$BATS_TEST_TMPDIR/handled" ]
}

@test "etc_run restores the TERM and INT traps of its caller" {
  PIDFILE="$BATS_TEST_TMPDIR/worker.pid"
  etc_http() {
    local deadline=$((SECONDS + 10))
    until [ -s "$PIDFILE" ] || [ "$SECONDS" -ge "$deadline" ]; do sleep 0.05; done
    kill -TERM "$(cat "$PIDFILE")"
    sleep 300.4444
  }
  h() { :; }
  etc_subscribe t h
  export ETC_LOG_LEVEL=error
  (
    trap 'echo mine' TERM
    trap 'echo mine-int' INT
    echo "$BASHPID" >"$PIDFILE"
    etc_run 2>"$BATS_TEST_TMPDIR/worker.log"
    trap -p TERM >"$BATS_TEST_TMPDIR/term.trap"
    trap -p INT >"$BATS_TEST_TMPDIR/int.trap"
  ) &
  TEST_WORKER=$!
  local rc=0
  wait "$TEST_WORKER" || rc=$?
  TEST_WORKER=""
  [ "$rc" -eq 0 ]
  grep -qF 'echo mine' "$BATS_TEST_TMPDIR/term.trap"
  grep -qF 'echo mine-int' "$BATS_TEST_TMPDIR/int.trap"
}

@test "etc_http traces no credential under set -x" {
  use_fake_curl
  echo 200 >"$FAKE/status"
  echo '{}' >"$FAKE/body"
  ETC_USERNAME=u ETC_PASSWORD=s3cr3t-basic
  set -x
  etc_http GET /engine 2>"$BATS_TEST_TMPDIR/trace" >/dev/null
  set +x
  grep -q 'curl' "$BATS_TEST_TMPDIR/trace" || grep -q 'etc_http' "$BATS_TEST_TMPDIR/trace"
  run grep -c 's3cr3t-basic' "$BATS_TEST_TMPDIR/trace"
  [ "$output" = 0 ]
  # tracing is on again after the call
  case "$-" in *x*) false ;; esac
}

@test "a Json value must be exactly one JSON text" {
  run etc_typed_value '   ' Json; [ "$status" -ne 0 ]
  run etc_typed_value '1 2' Json; [ "$status" -ne 0 ]
  run etc_typed_value '{"a":1} {"b":2}' Json; [ "$status" -ne 0 ]
  [ "$(etc_typed_value ' {"a":1} ' Json | jq -r .type)" = Json ]
}

@test "etc_http keeps its temporary files in the worker's folder while etc_run runs" {
  use_fake_curl
  echo 200 >"$FAKE/status"
  echo '{}' >"$FAKE/body"
  ETC__TMP="$BATS_TEST_TMPDIR/worker-tmp"
  mkdir -p "$ETC__TMP"
  etc_http POST /x '{"a":1}' >/dev/null
  # the body file went to curl from the worker's folder
  grep -q -- "@$ETC__TMP/operaton-etc." "$FAKE/argv"
}

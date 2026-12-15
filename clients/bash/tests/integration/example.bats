#!/usr/bin/env bats
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
#
# Runs the credit-check example end to end against a real engine: example/run.sh deploys the
# process and starts loan requests, example/worker.sh processes them.

setup_file() {
  load ../helpers
  EXAMPLE="$(cd "$BATS_TEST_DIRNAME/../../example" && pwd)"
  export EXAMPLE
  "$EXAMPLE/run.sh" deploy
  export EXAMPLE_RETRY_TIMEOUT=0 ETC_WORKER_ID="example-it-$$" ETC_ASYNC_RESPONSE_TIMEOUT=2000
  "$EXAMPLE/worker.sh" >"$BATS_FILE_TMPDIR/worker.log" 2>&1 &
  echo "$!" >"$BATS_FILE_TMPDIR/worker.pid"
}

teardown_file() {
  local pid
  pid="$(cat "$BATS_FILE_TMPDIR/worker.pid")"
  kill -TERM "$pid" 2>/dev/null || true
  wait "$pid" 2>/dev/null || true
}

setup() {
  load ../helpers
}

teardown() {
  if [ -z "${BATS_TEST_COMPLETED:-}" ]; then sed 's/^/# worker: /' "$BATS_FILE_TMPDIR/worker.log" >&3; fi
}

# loan CUSTOMER AMOUNT - starts a loan request and waits until it ended; prints the instance id.
loan() {
  local id
  id="$("$EXAMPLE/run.sh" start "$1" "$2")"
  wait_until 60 instance_ended "$id" >&2
  echo "$id"
}

@test "a good score within the limit is granted" {
  id="$(loan alice 5000)"
  [ "$(end_event "$id")" = LoanGranted ]
  [ "$(hist_var "$id" score)" = '{"value":780,"type":"Integer"}' ]
  [ "$(hist_var "$id" limit)" = '{"value":90000,"type":"Long"}' ]
  [ "$(hist_var "$id" checkedAt | jq -r .type)" = Date ]
}

@test "an amount above the limit is declined" {
  id="$(loan alice 500000)"
  [ "$(end_event "$id")" = LoanDeclined ]
  [ "$(hist_var "$id" approved)" = '{"value":false,"type":"Boolean"}' ]
}

@test "a low score gets no loan" {
  id="$(loan bob 100)"
  [ "$(end_event "$id")" = LoanDeclined ]
  [ "$(hist_var "$id" limit)" = '{"value":0,"type":"Long"}' ]
}

@test "an unknown customer is rejected through the BPMN error" {
  id="$(loan zed 100)"
  [ "$(end_event "$id")" = RequestRejected ]
  [ "$(hist_var "$id" reason)" = '{"value":"unknown customer zed","type":"String"}' ]
}

@test "a bureau outage is retried by the engine until the check succeeds" {
  id="$(loan flaky 1000)"
  [ "$(end_event "$id")" = LoanGranted ]
  [ "$(grep -c "credit bureau timed out for flaky" "$BATS_FILE_TMPDIR/worker.log")" -eq 2 ]
}

@test "run.sh result shows the outcome of an instance" {
  id="$(loan carol 20000)"
  run "$EXAMPLE/run.sh" result "$id"
  [ "$status" -eq 0 ]
  [[ "$output" == *"ended in: Loan granted"* ]]
  [[ "$output" == *"approved = true (Boolean)"* ]]
}

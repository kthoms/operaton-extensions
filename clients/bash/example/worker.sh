#!/usr/bin/env bash
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
#
# The credit-check worker: subscribes handlers/credit-check.sh to the topic credit-check and
# processes tasks until Ctrl-C (or TERM), which lets running handlers finish.
#
#   example/worker.sh        (from clients/bash; OPERATON_URL, OPERATON_USER, OPERATON_PASSWORD)
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=../operaton-etc.sh
source "$HERE/../operaton-etc.sh"

export ETC_BASE_URL="${OPERATON_URL:-http://localhost:8080/engine-rest}"
export ETC_WORKER_ID="${ETC_WORKER_ID:-credit-check-worker}"
export ETC_MAX_TASKS="${ETC_MAX_TASKS:-5}"            # credit checks running at once
export ETC_LOCK_DURATION="${ETC_LOCK_DURATION:-20000}" # renewed while a check runs
# A task that fails and becomes available again (retry timeout) does not wake a waiting
# long-polling request; a shorter long poll lets the retries of "flaky" show up quickly.
export ETC_ASYNC_RESPONSE_TIMEOUT="${ETC_ASYNC_RESPONSE_TIMEOUT:-10000}"
if [ -n "${OPERATON_USER:-}" ]; then
  # not exported: the handlers (separate processes) do not need the engine credentials
  ETC_USERNAME="$OPERATON_USER"
  ETC_PASSWORD="${OPERATON_PASSWORD:?OPERATON_PASSWORD is required with OPERATON_USER}"
fi

etc_subscribe credit-check "$HERE/handlers/credit-check.sh" \
  --vars customerId,amount \
  --process-definition-key credit-check \
  --retries 3 \
  --retry-timeout "${EXAMPLE_RETRY_TIMEOUT:-2000}"
etc_run

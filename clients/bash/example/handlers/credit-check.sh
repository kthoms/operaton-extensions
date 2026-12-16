#!/usr/bin/env bash
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
#
# Handler of the topic credit-check: looks the customer up at the (simulated) credit bureau and
# decides on the loan. Gets the task on stdin; the library comes through $ETC_LIB.
set -euo pipefail
# shellcheck source=../../operaton-etc.sh
source "$ETC_LIB"

BUREAU="$(dirname "$0")/../bureau.csv"

customer="$(etc_var customerId)"
amount="$(etc_var amount)"

# the bureau answers with the customer's score, or nothing for an unknown customer
score="$(awk -F, -v c="$customer" 'NR > 1 && $1 == c { print $2 }' "$BUREAU")"
if [ -z "$score" ]; then
  etc_set reason "unknown customer $customer"
  etc_bpmn_error UNKNOWN_CUSTOMER "no credit record for $customer"
fi

# "flaky" simulates a bureau outage: the first two attempts fail and are retried by the engine
if [ "$customer" = flaky ] && { [ -z "$(etc_task retries)" ] || [ "$(etc_task retries)" -gt 1 ]; }; then
  echo "credit bureau timed out for $customer" >&2
  exit 1
fi

# scores up to 600 get no loan, above that 500 per point
limit=0
if [ "$score" -gt 600 ]; then limit=$(((score - 600) * 500)); fi
approved=false
if [ "$amount" -le "$limit" ]; then approved=true; fi

echo "credit checked: customer=$customer score=$score amount=$amount limit=$limit approved=$approved" >&2
etc_set score "$score" Integer
etc_set limit "$limit" Long
etc_set approved "$approved" Boolean
etc_set checkedAt "$(date -u +%Y-%m-%dT%H:%M:%S.000+0000)" Date

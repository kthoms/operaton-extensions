#!/bin/sh
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0

# Creates the topics and subscriptions of the example through the Pub/Sub REST API.
#   init-pubsub.sh <base-url> <project>
set -eu
base=$1
project=$2

topic() {
  curl -sf -X PUT "$base/v1/projects/$project/topics/$1" > /dev/null
}

# subscription <name> <topic> <enable-message-ordering>
subscription() {
  curl -sf -X PUT "$base/v1/projects/$project/subscriptions/$1" \
    -H 'Content-Type: application/json' \
    -d "{\"topic\":\"projects/$project/topics/$2\",\"ackDeadlineSeconds\":30,\"enableMessageOrdering\":$3}" > /dev/null
}

topic order-placed
topic order-events
topic order-placed-dlq
subscription order-placed-engine order-placed false
subscription order-notifications order-events true
subscription order-audit order-events true
subscription order-placed-dlq-inspect order-placed-dlq false
echo "pubsub resources created"

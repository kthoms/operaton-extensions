#!/bin/bash
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0

# Runs inside LocalStack once it is ready: creates the two streams of the example, then signals readiness.
# The DynamoDB table for the consumer's checkpoints is created by the application (create-checkpoint-table: true).
set -euo pipefail

for stream in sensor-readings device-commands; do
  awslocal kinesis create-stream --stream-name "$stream" --shard-count 1
  awslocal kinesis wait stream-exists --stream-name "$stream"
done

touch /tmp/init-done

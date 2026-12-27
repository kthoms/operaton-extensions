#!/bin/bash
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0

# Runs inside LocalStack once DynamoDB is ready: creates the shipment-tracking table, then signals readiness.
set -euo pipefail
awslocal dynamodb create-table \
  --table-name shipment-tracking \
  --attribute-definitions AttributeName=shipmentId,AttributeType=S AttributeName=entry,AttributeType=S \
  --key-schema AttributeName=shipmentId,KeyType=HASH AttributeName=entry,KeyType=RANGE \
  --billing-mode PAY_PER_REQUEST
touch /tmp/init-done

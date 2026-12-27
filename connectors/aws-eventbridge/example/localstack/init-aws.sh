#!/bin/bash
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0

# Runs inside LocalStack once it is ready: creates the event bus `orders`, a rule that routes the OrderShipped events
# of the shipping source to the queue `order-events` (so the example can show what arrives), and the queue
# `delivery-checks` that the schedule targets. Names and ARNs are those of the default LocalStack account and region.
set -euo pipefail
ACCOUNT=000000000000
REGION=us-east-1

awslocal sqs create-queue --queue-name order-events > /dev/null
awslocal sqs create-queue --queue-name delivery-checks > /dev/null

awslocal events create-event-bus --name orders > /dev/null
awslocal events put-rule --name order-shipped --event-bus-name orders \
  --event-pattern '{"source":["com.example.shipping"],"detail-type":["OrderShipped"]}' > /dev/null
awslocal events put-targets --rule order-shipped --event-bus-name orders \
  --targets "Id=order-events-queue,Arn=arn:aws:sqs:$REGION:$ACCOUNT:order-events" > /dev/null

touch /tmp/init-done

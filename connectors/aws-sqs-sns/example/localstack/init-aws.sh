#!/bin/bash
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0

# Runs inside LocalStack once it is ready: creates the queues, the dead-letter queue and the topic of the example,
# then signals readiness. Names and ARNs are those of the default LocalStack account and region.
set -euo pipefail
ACCOUNT=000000000000
REGION=us-east-1

awslocal sqs create-queue --queue-name order-placed-dlq > /dev/null
awslocal sqs create-queue --queue-name order-placed --attributes \
  "{\"RedrivePolicy\":\"{\\\"deadLetterTargetArn\\\":\\\"arn:aws:sqs:$REGION:$ACCOUNT:order-placed-dlq\\\",\\\"maxReceiveCount\\\":\\\"5\\\"}\"}" > /dev/null
awslocal sqs create-queue --queue-name order-notifications > /dev/null
awslocal sqs create-queue --queue-name order-audit > /dev/null

TOPIC=$(awslocal sns create-topic --name order-events --query TopicArn --output text)
# the notification service gets the bare message, the audit queue the SNS envelope
awslocal sns subscribe --topic-arn "$TOPIC" --protocol sqs \
  --notification-endpoint "arn:aws:sqs:$REGION:$ACCOUNT:order-notifications" \
  --attributes RawMessageDelivery=true > /dev/null
awslocal sns subscribe --topic-arn "$TOPIC" --protocol sqs \
  --notification-endpoint "arn:aws:sqs:$REGION:$ACCOUNT:order-audit" > /dev/null

touch /tmp/init-done

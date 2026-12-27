#!/bin/sh
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0

# Runs inside LocalStack when S3 is ready: creates the archive bucket and marks the container healthy.
set -eu
awslocal s3 mb s3://claims-history
touch /tmp/bucket-created

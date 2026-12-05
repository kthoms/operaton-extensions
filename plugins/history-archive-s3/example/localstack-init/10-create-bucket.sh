#!/bin/sh
# Runs inside LocalStack when S3 is ready: creates the archive bucket and marks the container healthy.
set -eu
awslocal s3 mb s3://claims-history
touch /tmp/bucket-created

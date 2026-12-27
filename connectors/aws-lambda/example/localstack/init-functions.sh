#!/bin/bash
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0

# Runs inside LocalStack once Lambda is ready: creates one function per folder of /functions, then signals readiness.
set -euo pipefail
for dir in /functions/*/; do
  name=$(basename "$dir")
  python3 -c "import sys, zipfile; z = zipfile.ZipFile(sys.argv[1], 'w'); z.write(sys.argv[2], 'handler.py'); z.close()" \
    "/tmp/$name.zip" "$dir/handler.py"
  awslocal lambda create-function --function-name "$name" --runtime python3.12 --handler handler.handler --timeout 10 \
    --role arn:aws:iam::000000000000:role/lambda-role --zip-file "fileb:///tmp/$name.zip" > /dev/null
  awslocal lambda wait function-active-v2 --function-name "$name"
done
touch /tmp/init-done

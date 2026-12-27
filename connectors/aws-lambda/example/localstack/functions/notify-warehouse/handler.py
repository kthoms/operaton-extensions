# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0

"""Tells the warehouse to pick an order; invoked asynchronously, so its result is never read by the process."""


def handler(event, context):
    print("PICK order=%s customer=%s" % (event["orderId"], event["customer"]))
    return {"queued": True}

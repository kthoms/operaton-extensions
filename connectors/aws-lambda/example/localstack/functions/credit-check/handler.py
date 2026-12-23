# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0

"""Credit check of the order example: approves orders up to the customer's limit, raises CreditRejected above it.

An unknown customer is not handled on purpose: the KeyError is a bug in the function, and the process must show it
(the "Credit check failed" boundary event), not treat it as a rejection.
"""

CREDIT_LIMITS = {"ACME": 1000, "GLOBEX": 5000}


class CreditRejected(Exception):
    pass


def handler(event, context):
    limit = CREDIT_LIMITS[event["customer"]]
    amount = event["amount"]
    if amount > limit:
        raise CreditRejected(
            "credit limit of %d exceeded by order %s (%s)" % (limit, event["orderId"], amount)
        )
    return {"approved": True, "orderId": event["orderId"], "remainingCredit": limit - amount}

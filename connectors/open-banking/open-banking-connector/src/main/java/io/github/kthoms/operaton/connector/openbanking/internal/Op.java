/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingConfig;
import java.time.Clock;

/**
 * Everything one operation needs: its id (for messages), the parameters, the connection's settings and transport, the
 * deadline of the whole operation and where in a process it runs. Not API.
 *
 * @param id the connector id, for example {@code open-banking-accounts-list}
 * @param params the parameters of the call
 * @param config the validated settings of the connection
 * @param http the transport of the connection
 * @param deadline when the operation must be done
 * @param call where in a process the call runs (the source of the idempotency key)
 * @param clock the time source
 */
public record Op(
        String id,
        Params params,
        OpenBankingConfig config,
        Http http,
        Deadline deadline,
        CallContext call,
        Clock clock) {}

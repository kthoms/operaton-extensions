/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import io.github.kthoms.operaton.connector.payments.PaymentsConfig;

/**
 * Everything one operation needs: its id (for messages), the parameters, the connection's name, settings and
 * transport, and the deadline of the whole operation. Not API.
 *
 * @param id the connector id, for example {@code payments-create}
 * @param connection the name of the connection
 * @param params the parameters of the call
 * @param config the validated settings of the connection
 * @param http the transport of the connection
 * @param deadline when the operation must be done
 */
public record Op(String id, String connection, Params params, PaymentsConfig config, Http http, Deadline deadline) {}

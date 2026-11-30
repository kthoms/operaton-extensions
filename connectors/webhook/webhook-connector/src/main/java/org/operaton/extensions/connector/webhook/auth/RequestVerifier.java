/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.operaton.extensions.connector.webhook.auth;

import java.time.Instant;
import org.operaton.extensions.connector.webhook.RequestRejectedException;
import org.operaton.extensions.connector.webhook.WebhookRequest;

/**
 * Decides whether a delivery is authentic. Implementations are immutable and thread-safe, compare secrets in constant
 * time and never put a secret into a message.
 */
public interface RequestVerifier {

    /**
     * Verifies the request.
     *
     * @param request the delivery with its raw body
     * @param now the current time, for replay protection
     * @throws RequestRejectedException 401 when credentials are missing, 403 when they are wrong
     */
    void verify(WebhookRequest request, Instant now);
}

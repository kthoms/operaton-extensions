/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import java.time.Duration;

/**
 * A call did not finish within the account's {@code request-timeout}, counted over the whole exchange: connect,
 * request, response headers and the complete body. The call is not repeated, because Twilio may have processed it.
 */
public class TwilioTimeoutException extends TwilioException {

    private static final long serialVersionUID = 1L;

    private final transient Duration timeout;

    public TwilioTimeoutException(String message, Duration timeout, Throwable cause) {
        super(message, cause);
        this.timeout = timeout;
    }

    public Duration getTimeout() {
        return timeout;
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

/** The chat system answered, and the answer is a failure (HTTP 4xx/5xx, or {@code ok:false} from Slack). */
public class ChatSendException extends ChatException {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final String providerError;

    /**
     * @param httpStatus the HTTP status of the answer
     * @param providerError the provider's own error code or message; may be {@code null}
     */
    public ChatSendException(String message, int httpStatus, String providerError) {
        super(message);
        this.httpStatus = httpStatus;
        this.providerError = providerError;
    }

    /** The HTTP status of the failed call. */
    public int getHttpStatus() {
        return httpStatus;
    }

    /** The provider's error code (for example Slack's {@code channel_not_found}), or {@code null}. */
    public String getProviderError() {
        return providerError;
    }
}

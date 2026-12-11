/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import java.time.Duration;

/**
 * The Bot API answered with an error ({@code ok=false} or an HTTP error status). Carries the Bot API's {@code
 * error_code} and its description (a short Telegram-generated text such as {@code Forbidden: bot was blocked by the
 * user}); the bot token is never part of the message.
 */
public class TelegramApiException extends TelegramException {

    private static final long serialVersionUID = 1L;

    private final int errorCode;
    private final String description;
    private final Duration retryAfter;

    public TelegramApiException(String message, int errorCode, String description, Duration retryAfter) {
        super(message);
        this.errorCode = errorCode;
        this.description = description;
        this.retryAfter = retryAfter;
    }

    /** The Bot API's {@code error_code}, or the HTTP status when the answer carried none. */
    public int errorCode() {
        return errorCode;
    }

    /** The Bot API's description, cleaned of the bot token and cut to a readable length; may be empty. */
    public String description() {
        return description;
    }

    /** The wait Telegram asked for ({@code parameters.retry_after}) on flood control (429), else {@code null}. */
    public Duration retryAfter() {
        return retryAfter;
    }

    /** Whether a retry later may succeed: flood control (429) and server-side failures (5xx). */
    public boolean retryable() {
        return errorCode == 429 || errorCode >= 500;
    }
}

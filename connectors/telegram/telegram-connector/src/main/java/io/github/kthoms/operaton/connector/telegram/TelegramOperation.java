/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import java.util.Arrays;
import java.util.Locale;

/** The Bot API methods the connector calls; the parameters of each are documented in the README. */
public enum TelegramOperation {

    /** https://core.telegram.org/bots/api#sendmessage */
    SEND_MESSAGE("sendMessage"),
    /** https://core.telegram.org/bots/api#senddocument */
    SEND_DOCUMENT("sendDocument"),
    /** https://core.telegram.org/bots/api#sendphoto */
    SEND_PHOTO("sendPhoto"),
    /** https://core.telegram.org/bots/api#editmessagetext */
    EDIT_MESSAGE_TEXT("editMessageText"),
    /** https://core.telegram.org/bots/api#deletemessage */
    DELETE_MESSAGE("deleteMessage"),
    /** https://core.telegram.org/bots/api#answercallbackquery */
    ANSWER_CALLBACK_QUERY("answerCallbackQuery");

    private final String method;

    TelegramOperation(String method) {
        this.method = method;
    }

    /** The Bot API method name, as in the URL. */
    public String method() {
        return method;
    }

    /**
     * The operation for a Bot API method name, compared case-insensitively.
     *
     * @throws TelegramException for an unknown name; the message lists the supported ones
     */
    public static TelegramOperation of(String name) {
        if (name != null) {
            String wanted = name.trim().toLowerCase(Locale.ROOT);
            for (TelegramOperation operation : values()) {
                if (operation.method.toLowerCase(Locale.ROOT).equals(wanted)) {
                    return operation;
                }
            }
        }
        throw new TelegramException("Unknown Telegram method '" + name + "'; supported: "
                + Arrays.stream(values()).map(TelegramOperation::method).toList());
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import java.util.Objects;

/**
 * One message to send. {@code to} is an E.164 number, {@code from} an E.164 number, an
 * alphanumeric sender id or {@code null} for the configured default; validated by {@link
 * PhoneNumbers}.
 *
 * @param config the provider configuration name, or {@code null} for the default
 * @param to the recipient, E.164 ({@code +4915112345678})
 * @param from the sender, or {@code null} for the configuration's default sender
 * @param text the message text, 1 to {@value #MAX_TEXT_LENGTH} characters
 * @param statusMessageName the BPMN message the delivery status is correlated to
 */
public record SmsMessage(String config, String to, String from, String text, String statusMessageName) {

    /** The longest text accepted (Twilio's limit; providers split it into segments). */
    public static final int MAX_TEXT_LENGTH = 1600;

    public SmsMessage {
        PhoneNumbers.requireE164(to, "to");
        if (from != null) {
            PhoneNumbers.requireSender(from, "from");
        }
        Objects.requireNonNull(text, "text");
        if (text.isBlank()) {
            throw new SmsException("The SMS text is empty");
        }
        if (text.length() > MAX_TEXT_LENGTH) {
            throw new SmsException(
                    "The SMS text has " + text.length() + " characters, more than the maximum of " + MAX_TEXT_LENGTH);
        }
        SmsReference.requireMessageName(statusMessageName);
    }

    /** A copy with {@code from} set. */
    public SmsMessage withFrom(String sender) {
        return new SmsMessage(config, to, sender, text, statusMessageName);
    }
}

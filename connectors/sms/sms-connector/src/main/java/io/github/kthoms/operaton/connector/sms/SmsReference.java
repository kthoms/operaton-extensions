/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The reference a message carries to the provider and back in its delivery callbacks: {@code
 * <processInstanceId>:<statusMessageName>:<nonce>}. The callback handler correlates the BPMN message
 * {@code statusMessageName} to that process instance, and only while the process instance holds this exact
 * reference in the variable {@link #awaitedVariable()}: the sender writes it, so a stale, replayed or made-up
 * reference matches nothing.
 *
 * @param processInstanceId the process instance that sent the message
 * @param statusMessageName the BPMN message the delivery status is correlated to
 * @param nonce 16 random hex digits that make every reference unique
 */
public record SmsReference(String processInstanceId, String statusMessageName, String nonce) {

    /** The default BPMN message name of delivery-status callbacks. */
    public static final String DEFAULT_STATUS_MESSAGE = "SmsDeliveryStatus";

    /** The prefix of the process variable that holds the reference a process instance waits for. */
    public static final String AWAITED_VARIABLE_PREFIX = "smsAwaitedReference_";

    private static final Pattern PROCESS_INSTANCE_ID = Pattern.compile("[\\x21-\\x7e]{1,64}");
    private static final Pattern MESSAGE_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_.-]{0,29}");
    private static final Pattern NONCE = Pattern.compile("[0-9a-f]{16}");
    private static final SecureRandom RANDOM = new SecureRandom();

    public SmsReference {
        Objects.requireNonNull(processInstanceId, "processInstanceId");
        if (!PROCESS_INSTANCE_ID.matcher(processInstanceId).matches()) {
            throw new SmsException(
                    "A process instance id of 1 to 64 printable ASCII characters without spaces is required for an SMS"
                            + " reference");
        }
        requireMessageName(statusMessageName);
        if (nonce == null || !NONCE.matcher(nonce).matches()) {
            throw new SmsException("The nonce of an SMS reference must be 16 lower-case hex digits");
        }
    }

    /** A new reference with a random nonce. */
    public static SmsReference create(String processInstanceId, String statusMessageName) {
        byte[] bytes = new byte[8];
        RANDOM.nextBytes(bytes);
        return new SmsReference(
                processInstanceId, statusMessageName, HexFormat.of().formatHex(bytes));
    }

    /**
     * Parses a reference written by {@link #toString()}.
     *
     * @throws SmsException when {@code text} is not one
     */
    public static SmsReference parse(String text) {
        if (text == null || text.isBlank()) {
            throw new SmsException("The callback carries no SMS reference");
        }
        int nonceSeparator = text.lastIndexOf(':');
        int nameSeparator = nonceSeparator > 0 ? text.lastIndexOf(':', nonceSeparator - 1) : -1;
        if (nameSeparator <= 0) {
            throw new SmsException("The callback's SMS reference is malformed");
        }
        return new SmsReference(
                text.substring(0, nameSeparator),
                text.substring(nameSeparator + 1, nonceSeparator),
                text.substring(nonceSeparator + 1));
    }

    /**
     * Returns {@code name} when it is a valid status message name: a letter, then up to 29 letters, digits,
     * '_', '.' or '-' (it travels inside the reference, which Vonage limits to 100 characters).
     */
    public static String requireMessageName(String name) {
        if (name == null || !MESSAGE_NAME.matcher(name).matches()) {
            throw new SmsException("The status message name '" + name
                    + "' is invalid: a letter followed by up to 29 letters, digits, '_', '.' or '-'");
        }
        return name;
    }

    /**
     * The process variable {@code smsAwaitedReference_<statusMessageName>} of the process instance: the sender sets it
     * to this reference, the callback handler correlates only while it still holds it and sets it to {@code null}
     * with the correlation.
     */
    public String awaitedVariable() {
        return AWAITED_VARIABLE_PREFIX + statusMessageName;
    }

    @Override
    public String toString() {
        return processInstanceId + ":" + statusMessageName + ":" + nonce;
    }
}

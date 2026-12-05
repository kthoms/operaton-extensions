/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.outbound;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A message to send to an SQS queue or an SNS topic. Immutable; validated on construction against the limits of the
 * services, so that a bad message fails when the task runs (and rolls the transaction back) rather than after the
 * commit.
 *
 * @param service SQS or SNS
 * @param destination the queue URL or the topic ARN
 * @param body the message body (SQS) or message (SNS), not empty
 * @param subject the SNS subject, {@code null} for SQS or none
 * @param attributes the message attributes, at most {@value #MAX_ATTRIBUTES}
 * @param delaySeconds the delivery delay of an SQS message (0 to 900), {@code null} for the queue's default
 * @param groupId the message group id (required for FIFO queues and topics), may be {@code null}
 * @param deduplicationId the deduplication id of a FIFO message, may be {@code null} (content-based deduplication)
 */
public record OutboundMessage(
        Service service,
        String destination,
        String body,
        String subject,
        Map<String, MessageAttribute> attributes,
        Integer delaySeconds,
        String groupId,
        String deduplicationId) {

    /** The most message attributes SQS and SNS accept. */
    public static final int MAX_ATTRIBUTES = 10;

    /** The longest delivery delay of SQS. */
    public static final int MAX_DELAY_SECONDS = 900;

    private static final int MAX_SUBJECT_LENGTH = 100;
    private static final Pattern ATTRIBUTE_NAME = Pattern.compile("[A-Za-z0-9_.-]{1,256}");

    /** The target service. */
    public enum Service {
        SQS,
        SNS
    }

    public OutboundMessage {
        Objects.requireNonNull(service, "service");
        if (destination == null || destination.isBlank()) {
            throw new IllegalArgumentException(service + ": the destination must not be blank");
        }
        if (body == null || body.isEmpty()) {
            throw new IllegalArgumentException(service + " message for '" + destination + "': the body is required");
        }
        if (subject != null) {
            if (service != Service.SNS) {
                throw new IllegalArgumentException("SQS message for '" + destination + "': a subject is only for SNS");
            }
            if (subject.length() > MAX_SUBJECT_LENGTH) {
                throw new IllegalArgumentException("SNS message for '" + destination + "': the subject has "
                        + subject.length() + " characters, the limit is " + MAX_SUBJECT_LENGTH);
            }
        }
        attributes = attributes == null ? Map.of() : validated(service, destination, attributes);
        if (delaySeconds != null) {
            if (service != Service.SQS) {
                throw new IllegalArgumentException(
                        "SNS message for '" + destination + "': a delivery delay is only for SQS");
            }
            if (delaySeconds < 0 || delaySeconds > MAX_DELAY_SECONDS) {
                throw new IllegalArgumentException("SQS message for '" + destination
                        + "': delaySeconds must be between 0 and " + MAX_DELAY_SECONDS + ", was " + delaySeconds);
            }
        }
        boolean fifo = destination.endsWith(".fifo");
        if (isBlank(groupId)) {
            groupId = null;
            if (fifo) {
                throw new IllegalArgumentException(
                        service + " message for FIFO destination '" + destination + "': messageGroupId is required");
            }
        }
        if (isBlank(deduplicationId)) {
            deduplicationId = null;
        }
        if (fifo && delaySeconds != null && delaySeconds > 0) {
            throw new IllegalArgumentException("SQS message for FIFO queue '" + destination
                    + "': per-message delivery delay is not supported by FIFO queues");
        }
        if (deduplicationId != null && !fifo) {
            throw new IllegalArgumentException(service + " message for '" + destination
                    + "': messageDeduplicationId is only for FIFO queues and topics");
        }
    }

    private static Map<String, MessageAttribute> validated(
            Service service, String destination, Map<String, MessageAttribute> attributes) {
        if (attributes.size() > MAX_ATTRIBUTES) {
            throw new IllegalArgumentException(service + " message for '" + destination + "' has "
                    + attributes.size() + " message attributes " + attributes.keySet() + "; the limit is "
                    + MAX_ATTRIBUTES + " (set processAttributes=false to drop the operaton-* attributes)");
        }
        Map<String, MessageAttribute> copy = new LinkedHashMap<>();
        attributes.forEach((name, value) -> {
            if (name == null
                    || !ATTRIBUTE_NAME.matcher(name).matches()
                    || name.startsWith(".")
                    || name.endsWith(".")
                    || name.contains("..")) {
                throw new IllegalArgumentException(service + " message for '" + destination
                        + "': invalid message attribute name '" + name
                        + "' (letters, digits, underscore, hyphen and single periods, 1 to 256 characters)");
            }
            String lower = name.toLowerCase(java.util.Locale.ROOT);
            if (lower.startsWith("aws.") || lower.startsWith("amazon.")) {
                throw new IllegalArgumentException(service + " message for '" + destination
                        + "': message attribute names must not start with AWS. or Amazon.: '" + name + "'");
            }
            copy.put(name, Objects.requireNonNull(value, "attribute " + name));
        });
        return Collections.unmodifiableMap(copy);
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    /** Whether the destination is a FIFO queue or topic. */
    public boolean isFifo() {
        return destination.endsWith(".fifo");
    }

    @Override
    public String toString() {
        return "OutboundMessage[" + service + " " + destination + ", " + attributes.size() + " attributes]";
    }
}

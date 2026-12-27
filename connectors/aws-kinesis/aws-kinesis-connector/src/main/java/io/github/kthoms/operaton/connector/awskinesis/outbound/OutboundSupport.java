/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.outbound;

import io.github.kthoms.operaton.connector.awskinesis.AwsConnection;
import io.github.kthoms.operaton.connector.awskinesis.internal.Values;
import java.nio.charset.StandardCharsets;

/** What {@link PutRecordAction} and {@link PutRecordsAction} share: the data of a record and the delivery. */
final class OutboundSupport {

    private OutboundSupport() {}

    /**
     * The bytes of a data value: a byte array as it is, everything else as text in UTF-8 (maps, lists and beans as
     * JSON, see {@link Values#toText}).
     *
     * @throws IllegalArgumentException when the value is absent or empty; the message does not quote it
     */
    static byte[] dataOf(Object value, String where) {
        if (value instanceof byte[] bytes) {
            return bytes;
        }
        String text = Values.toText(value);
        if (text == null || text.isEmpty()) {
            throw new IllegalArgumentException(where + ": the data is required");
        }
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Sends or schedules the records according to the delivery mode.
     *
     * @return what happened
     */
    static SendOutcome deliver(
            RecordSender sender, AwsConnection connection, OutboundMessage message, DeliveryMode mode) {
        if (mode == DeliveryMode.IMMEDIATE) {
            return new SendOutcome(mode, message.records().size(), sender.sendNow(connection, message));
        }
        sender.sendAfterCommit(connection, message);
        return new SendOutcome(mode, message.records().size(), null);
    }
}

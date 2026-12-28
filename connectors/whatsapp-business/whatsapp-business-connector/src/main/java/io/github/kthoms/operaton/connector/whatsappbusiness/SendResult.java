/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

/**
 * What WhatsApp confirmed for a sent message. A field is {@code null} when the confirmation did not carry it (ERR-9:
 * the message was accepted, so a confirmation that cannot be read in full never fails the call).
 *
 * @param messageId the id of the message ({@code wamid...}), used to correlate delivery status updates
 * @param recipient the {@code wa_id} WhatsApp resolved the recipient to
 * @param messageStatus the {@code message_status} of the answer, for example {@code accepted}
 */
public record SendResult(String messageId, String recipient, String messageStatus) {}

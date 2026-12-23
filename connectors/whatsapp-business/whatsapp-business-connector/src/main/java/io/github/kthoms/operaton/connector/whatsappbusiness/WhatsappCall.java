/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import java.util.Map;
import java.util.Set;

/**
 * A validated send: the request body for the Graph API, the error kinds that become a BPMN error and the key that makes
 * a repeated execution of the same step send nothing twice.
 *
 * @param payload the body of {@code POST /{phone-number-id}/messages}
 * @param bpmnErrorOn the non-retryable error kinds that are thrown as a {@code BpmnError}
 * @param idempotencyKey the key of this send, or {@code null} when the call has none
 * @param description a short description for logs and messages, free of message text and credentials
 */
public record WhatsappCall(
        Map<String, Object> payload, Set<WhatsappErrorKind> bpmnErrorOn, String idempotencyKey, String description) {}

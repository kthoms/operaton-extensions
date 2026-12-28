/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

/**
 * What the connector reports about an envelope.
 *
 * @param envelopeId the envelope id
 * @param status DocuSign's status: created, sent, delivered, completed, declined, voided ...
 * @param statusDateTime when the status last changed (ISO 8601 text as DocuSign sent it), or {@code null}
 * @param voidedReason the reason of a voided envelope, or {@code null}
 */
public record EnvelopeSummary(String envelopeId, String status, String statusDateTime, String voidedReason) {}

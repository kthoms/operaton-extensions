/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

/**
 * The end user's consent does not allow the operation: it ran out, was rejected or was never given. A process
 * can model this as a business error (the {@code bpmnErrorOn} parameter turns it into a BPMN error), for example to
 * ask for a renewal.
 */
public class OpenBankingConsentException extends OpenBankingException {

    private static final long serialVersionUID = 1L;

    /** What is wrong with the consent. */
    public enum Kind {
        /** The consent expired; a new one is needed ({@code consent-renew}). */
        CONSENT_EXPIRED,
        /** The consent was rejected, failed, or the end user has not completed it yet. */
        CONSENT_NOT_GRANTED;

        /** The code of the BPMN error. */
        public String bpmnErrorCode() {
            return "OPEN_BANKING_" + name();
        }
    }

    private final Kind kind;

    public OpenBankingConsentException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    /** What is wrong with the consent. */
    public Kind kind() {
        return kind;
    }
}

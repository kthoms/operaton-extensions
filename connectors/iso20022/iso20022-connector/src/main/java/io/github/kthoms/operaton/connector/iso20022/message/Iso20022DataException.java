/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

/**
 * The data of an operation is invalid: a message that is not well-formed or not the expected ISO 20022 message, a
 * message that exceeds a limit or contains a DTD, or input for a payment file that breaks a SEPA rule (an IBAN with a
 * wrong checksum, an amount with three decimals). A process can handle it as a business error: the
 * {@code bpmnErrorCode} parameter turns it into a BPMN error with that code. Without the parameter it fails the job
 * like any other exception.
 */
public class Iso20022DataException extends Iso20022OperationException {

    private static final long serialVersionUID = 1L;

    public Iso20022DataException(String message) {
        super(message);
    }

    public Iso20022DataException(String message, Throwable cause) {
        super(message, cause);
    }

    /** A failure of the XML parser or the message model; see {@link Iso20022OperationException.LibraryFailure}. */
    public static Iso20022DataException libraryFailure(String what, Throwable original) {
        return new Iso20022DataException(
                Iso20022OperationException.describe(what, original),
                new Iso20022OperationException.LibraryFailure(original));
    }
}

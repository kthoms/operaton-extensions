/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

/**
 * The data of an operation is invalid: a document that is not well-formed XML or not an invoice, a document that
 * exceeds a limit or contains a DTD, input for an invoice to create that breaks a rule (a missing mandatory field, an
 * unknown currency, an amount that is not a number), or an invoice that does not pass the rules of EN 16931 where the
 * operation demands it. A process can handle it as a business error: the {@code bpmnErrorCode} parameter turns it into
 * a BPMN error with that code. Without the parameter it fails the job like any other exception.
 */
public class EInvoiceDataException extends EInvoiceOperationException {

    private static final long serialVersionUID = 1L;

    public EInvoiceDataException(String message) {
        super(message);
    }

    public EInvoiceDataException(String message, Throwable cause) {
        super(message, cause);
    }

    /** A failure of the XML parser or the message model; see {@link EInvoiceOperationException.LibraryFailure}. */
    public static EInvoiceDataException libraryFailure(String what, Throwable original) {
        return new EInvoiceDataException(
                EInvoiceOperationException.describe(what, original),
                new EInvoiceOperationException.LibraryFailure(original));
    }
}

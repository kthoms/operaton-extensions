/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.message;

/**
 * The data of an operation is invalid: a message that is not well-formed or not the expected EDI message, a
 * message that exceeds a limit, a schema document that contains a DTD, or an interchange model that cannot be written
 * (a missing control number, a value that holds a delimiter the standard cannot escape). A process can handle it as a business error: the
 * {@code bpmnErrorCode} parameter turns it into a BPMN error with that code. Without the parameter it fails the job
 * like any other exception.
 */
public class EdiDataException extends EdiOperationException {

    private static final long serialVersionUID = 1L;

    public EdiDataException(String message) {
        super(message);
    }

    public EdiDataException(String message, Throwable cause) {
        super(message, cause);
    }

    /** A failure of the XML parser or the message model; see {@link EdiOperationException.LibraryFailure}. */
    public static EdiDataException libraryFailure(String what, Throwable original) {
        return new EdiDataException(
                EdiOperationException.describe(what, original), new EdiOperationException.LibraryFailure(original));
    }
}

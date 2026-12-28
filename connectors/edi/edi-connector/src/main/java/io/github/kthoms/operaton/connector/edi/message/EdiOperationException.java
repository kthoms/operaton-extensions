/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.message;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * An EDI operation failed because it was called wrongly (an unknown parameter, a missing required parameter, an
 * unsupported value of a setting). Unchecked, so it reaches the engine: the job fails, retries and creates an
 * incident. Messages name parameters and fields, never values (party identifiers, names, quantities, prices).
 *
 * <p>A failure caused by the <em>data</em> (a malformed interchange, a wrong segment count, a control reference that does not match) is the subclass
 * {@link EdiDataException}, which {@code bpmnErrorCode} can turn into a BPMN error.
 */
public class EdiOperationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private static final Logger LOG = LoggerFactory.getLogger(EdiOperationException.class);

    public EdiOperationException(String message) {
        super(message);
    }

    public EdiOperationException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * A failure of a library that parsed or wrote a message: the message names the operation and the original
     * exception class only, and the cause is a {@link LibraryFailure} that keeps the original class name and stack
     * frames but neither its message nor its own causes, because parser messages can quote document content and the
     * chained causes end up in the stored job stack trace. Only the operation and the exception class are logged
     * (at DEBUG), never the original message or its causes: they can quote the document.
     */
    static String describe(String what, Throwable original) {
        LOG.debug("{} ({})", what, original.getClass().getName());
        return "%s (%s)".formatted(what, original.getClass().getSimpleName());
    }

    /** An operation failure caused by a library exception; see {@link #describe}. The cause is a {@link LibraryFailure}. */
    public static EdiOperationException libraryFailure(String what, Throwable original) {
        return new EdiOperationException(describe(what, original), new LibraryFailure(original));
    }

    /** The original library exception without its message and causes: class name and stack frames only. */
    public static final class LibraryFailure extends RuntimeException {

        private static final long serialVersionUID = 1L;

        LibraryFailure(Throwable original) {
            super(original.getClass().getName(), null, false, true);
            setStackTrace(original.getStackTrace());
        }
    }
}

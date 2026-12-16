/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A data transformation failed: invalid input or parameters, a syntax error in an expression, a runtime error of the
 * expression, or a limit that was exceeded. Unchecked, so it reaches the engine: the job fails, retries and creates an
 * incident. Messages name parameters, positions and limits, never the content of the data.
 */
public class DataTransformException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private static final Logger LOG = LoggerFactory.getLogger(DataTransformException.class);

    public DataTransformException(String message) {
        super(message);
    }

    public DataTransformException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * A failure of a library that parsed or evaluated data: the message is the given text, and the cause is a
     * {@link LibraryFailure} that keeps the original class name and stack frames but neither its message nor its own
     * causes, because library messages can quote data and the chained causes end up in the stored job stack trace.
     * The full original goes to the engine log at DEBUG for the operator.
     */
    public static DataTransformException libraryFailure(String message, Throwable original) {
        LOG.debug("{}", message, original);
        return new DataTransformException(message, new LibraryFailure(original));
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

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * An E-Invoice operation failed because it was called wrongly (an unknown parameter, a missing required parameter, an
 * unsupported value of a setting). Unchecked, so it reaches the engine: the job fails, retries and creates an
 * incident. Messages name parameters and fields, never values (IBANs, names, amounts).
 *
 * <p>A failure caused by the <em>data</em> (an unparseable invoice, a missing mandatory field) is the subclass
 * {@link EInvoiceDataException}, which {@code bpmnErrorCode} can turn into a BPMN error.
 */
public class EInvoiceOperationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private static final Logger LOG = LoggerFactory.getLogger(EInvoiceOperationException.class);

    public EInvoiceOperationException(String message) {
        super(message);
    }

    public EInvoiceOperationException(String message, Throwable cause) {
        super(message, cause);
    }

    private static final int MAX_NAME_LENGTH = 100;

    /**
     * A name that came from a caller or a document (a parameter, a map key, an operation, a profile), made safe to put
     * into a message: returned as it is when it is a short identifier (letters, digits, {@code _ - . $ :}), else a
     * placeholder that says so. A message must never carry a value of unbounded length or with line breaks: it is
     * stored with the job, shown in Cockpit and written to the log.
     */
    public static String name(String value) {
        if (value == null) {
            return "(null)";
        }
        if (value.isEmpty() || value.length() > MAX_NAME_LENGTH) {
            return "(a name of " + (value.isEmpty() ? "no" : "more than " + MAX_NAME_LENGTH) + " characters)";
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean plain = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '_'
                    || c == '-'
                    || c == '.'
                    || c == '$'
                    || c == ':';
            if (!plain) {
                return "(a name with characters other than letters, digits and _ - . $ :)";
            }
        }
        return value;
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

    /** The original library exception without its message and causes: class name and stack frames only. */
    public static final class LibraryFailure extends RuntimeException {

        private static final long serialVersionUID = 1L;

        LibraryFailure(Throwable original) {
            super(original.getClass().getName(), null, false, true);
            setStackTrace(original.getStackTrace());
        }
    }
}

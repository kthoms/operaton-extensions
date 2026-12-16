/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import java.io.IOException;

/**
 * Raised inside a writer that a library writes to, to stop it; carries the {@link DataTransformException} that is
 * reported to the caller once the library has unwound.
 */
final class LimitIOException extends IOException {

    private static final long serialVersionUID = 1L;

    private final transient DataTransformException failure;

    LimitIOException(DataTransformException failure) {
        super(failure.getMessage());
        this.failure = failure;
    }

    DataTransformException failure() {
        return failure;
    }

    /** The limit failure somewhere in the cause chain of {@code error} (including SAX and transformer wrappers), or null. */
    static DataTransformException find(Throwable error) {
        for (Throwable current : chain(error)) {
            if (current instanceof LimitIOException limit) {
                return limit.failure;
            }
            if (current instanceof DataTransformException failure) {
                return failure;
            }
        }
        return null;
    }

    /** The first exception of the given type in the cause chain of {@code error}, or null. */
    static <T extends Throwable> T findCause(Throwable error, Class<T> type) {
        for (Throwable current : chain(error)) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }
        }
        return null;
    }

    /** The exception and its causes, following the wrapped exceptions of SAX and transformer exceptions too. */
    private static java.util.List<Throwable> chain(Throwable error) {
        java.util.List<Throwable> chain = new java.util.ArrayList<>();
        Throwable current = error;
        for (int depth = 0; current != null && depth < 20; depth++) {
            chain.add(current);
            Throwable next = current.getCause();
            if (next == null && current instanceof org.xml.sax.SAXException sax) {
                next = sax.getException();
            }
            if (next == null && current instanceof javax.xml.transform.TransformerException transformer) {
                next = transformer.getException();
            }
            current = next == current ? null : next;
        }
        return chain;
    }
}

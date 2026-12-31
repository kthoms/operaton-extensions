/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode;

/**
 * A barcode operation failed: invalid input, an image that cannot be read, content a format cannot encode, or a limit
 * that was exceeded. Unchecked, so it reaches the engine: the job fails, retries and creates an incident. A barcode
 * that is not found in an image is no failure: the decode operation reports it as {@code found=false}.
 */
public class BarcodeConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public BarcodeConnectorException(String message) {
        super(message);
    }

    public BarcodeConnectorException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * A failure of a library that read or wrote an image or a barcode: the message names what was attempted and the
     * original exception class only, and the cause is a {@link LibraryFailure} that keeps the original class name and
     * stack frames but neither its message nor its own causes, because library messages may quote the content of the
     * barcode or the image, and the chained causes end up in the stored job stack trace.
     */
    public static BarcodeConnectorException libraryFailure(String what, Throwable original) {
        return new BarcodeConnectorException(
                "%s (%s)".formatted(what, original.getClass().getSimpleName()), new LibraryFailure(original));
    }

    /**
     * A classified failure of a library: the message is the given one (it names no content), and the cause is a
     * {@link LibraryFailure} of the original exception.
     */
    public static BarcodeConnectorException classified(String message, Throwable original) {
        return new BarcodeConnectorException(message, new LibraryFailure(original));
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

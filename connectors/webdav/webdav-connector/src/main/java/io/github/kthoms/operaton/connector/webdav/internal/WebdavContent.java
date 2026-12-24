/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import io.github.kthoms.operaton.connector.webdav.WebdavFileTooLargeException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The bytes to upload. Not API. */
public record WebdavContent(byte[] bytes) {

    /** Throws for a {@link Path} or {@link File}: it would read a file from the engine host. */
    public static void rejectHostFile(String operation, Object value) {
        if (value instanceof Path || value instanceof File) {
            throw new WebdavConnectorException(
                    operation + ": 'content' must be a byte[], String, InputStream or file variable;"
                            + " a java.io.File or java.nio.file.Path is refused because it would read a file"
                            + " from the engine host");
        }
    }

    /**
     * Converts a process or request value: {@code byte[]}, {@code String} (UTF-8), {@link
     * InputStream} (read and closed, as process file variables arrive), {@link FileValue}. At most
     * {@code maxBytes} are read.
     *
     * @throws WebdavFileTooLargeException when the content is longer than {@code maxBytes}
     * @throws WebdavConnectorException for a missing or unsupported value, and for a {@link Path}
     *     or {@link File}
     */
    public static WebdavContent of(String operation, Object value, long maxBytes) {
        try {
            if (value == null) {
                throw new WebdavConnectorException(operation + ": 'content' is required but was null");
            }
            if (value instanceof byte[] bytes) {
                return checked(operation, bytes, maxBytes);
            }
            if (value instanceof String text) {
                return checked(operation, text.getBytes(StandardCharsets.UTF_8), maxBytes);
            }
            if (value instanceof FileValue file) {
                try (InputStream stream = file.getValue()) {
                    if (stream == null) {
                        throw new WebdavConnectorException(operation + ": the file variable has no content");
                    }
                    return read(operation, stream, maxBytes);
                }
            }
            if (value instanceof InputStream stream) {
                try (stream) {
                    return read(operation, stream, maxBytes);
                }
            }
            rejectHostFile(operation, value);
        } catch (IOException e) {
            throw new WebdavConnectorException(
                    operation + ": cannot read the content to upload ("
                            + e.getClass().getSimpleName() + ")",
                    new RedactedCause(e));
        }
        throw new WebdavConnectorException(
                operation + ": 'content' must be a byte[], String, InputStream or file variable");
    }

    private static WebdavContent read(String operation, InputStream stream, long maxBytes) throws IOException {
        byte[] bytes = stream.readNBytes((int) Math.min(maxBytes + 1, Integer.MAX_VALUE));
        return checked(operation, bytes, maxBytes);
    }

    private static WebdavContent checked(String operation, byte[] bytes, long maxBytes) {
        if (bytes.length > maxBytes) {
            throw new WebdavFileTooLargeException(
                    operation + ": the content is larger than max-upload-bytes (" + maxBytes + "), nothing was sent");
        }
        return new WebdavContent(bytes);
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.internal;

import io.github.kthoms.operaton.connector.sftp.SftpConnectorException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The bytes to upload, with the file name that the source value implies, if any. Not API. */
public record SftpContent(byte[] bytes, String fileName) {

    /** Throws for a {@link Path} or {@link File}: it would read a file from the engine host. */
    public static void rejectHostFile(String operation, Object value) {
        if (value instanceof Path || value instanceof File) {
            throw new SftpConnectorException(
                    operation + ": 'content' must be a byte[], String, InputStream or file variable;"
                            + " a java.io.File or java.nio.file.Path is refused because it would read a file"
                            + " from the engine host");
        }
    }

    /**
     * Converts a process or request value: {@code byte[]}, {@code String} (UTF-8), {@link
     * InputStream} (read fully and closed, as process file variables arrive), {@link FileValue}.
     * A {@link Path} or {@link File} is refused: it would read a file from the engine host.
     */
    public static SftpContent of(String operation, Object value) {
        try {
            if (value == null) {
                throw new SftpConnectorException(operation + ": 'content' is required but was null");
            }
            if (value instanceof byte[] bytes) {
                return new SftpContent(bytes, null);
            }
            if (value instanceof String text) {
                return new SftpContent(text.getBytes(StandardCharsets.UTF_8), null);
            }
            if (value instanceof FileValue file) {
                try (InputStream stream = file.getValue()) {
                    if (stream == null) {
                        throw new SftpConnectorException(operation + ": the file variable has no content");
                    }
                    return new SftpContent(stream.readAllBytes(), file.getFilename());
                }
            }
            if (value instanceof InputStream stream) {
                try (stream) {
                    return new SftpContent(stream.readAllBytes(), null);
                }
            }
            rejectHostFile(operation, value);
        } catch (IOException e) {
            throw new SftpConnectorException(operation + ": cannot read the content to upload: " + e.getMessage(), e);
        }
        throw new SftpConnectorException(
                operation + ": 'content' must be a byte[], String, InputStream or file variable, was "
                        + value.getClass().getName());
    }
}

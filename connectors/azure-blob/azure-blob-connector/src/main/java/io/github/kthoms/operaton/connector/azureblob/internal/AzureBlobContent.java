/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.internal;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobConnectorException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The bytes to upload, with the content type and file name that the source value implies. Not API. */
public record AzureBlobContent(byte[] bytes, String contentType, String fileName) {

    private static final String BINARY = "application/octet-stream";

    /**
     * Converts a process or request value: {@code byte[]}, {@code String} (UTF-8), {@link
     * InputStream} (read fully and closed, as process file variables arrive) or {@link FileValue}.
     * {@link java.io.File} and {@link java.nio.file.Path} are refused on purpose: the value comes
     * from process data, and it must never make the connector read a file of the engine host.
     */
    public static AzureBlobContent of(String operation, Object value) {
        try {
            if (value == null) {
                throw new AzureBlobConnectorException(operation + ": 'content' is required but was null");
            }
            if (value instanceof byte[] bytes) {
                return new AzureBlobContent(bytes, BINARY, null);
            }
            if (value instanceof String text) {
                return new AzureBlobContent(text.getBytes(StandardCharsets.UTF_8), "text/plain; charset=utf-8", null);
            }
            if (value instanceof FileValue file) {
                try (InputStream stream = file.getValue()) {
                    if (stream == null) {
                        throw new AzureBlobConnectorException(operation + ": the file variable has no content");
                    }
                    String type = file.getMimeType() != null ? file.getMimeType() : BINARY;
                    return new AzureBlobContent(stream.readAllBytes(), type, file.getFilename());
                }
            }
            if (value instanceof InputStream stream) {
                try (stream) {
                    return new AzureBlobContent(stream.readAllBytes(), BINARY, null);
                }
            }
        } catch (IOException e) {
            throw new AzureBlobConnectorException(
                    operation + ": cannot read the content to upload: " + e.getMessage(), e);
        }
        if (value instanceof java.io.File || value instanceof java.nio.file.Path) {
            throw new AzureBlobConnectorException(operation + ": 'content' must not be a File or Path: the connector"
                    + " never reads files of the engine host; pass the bytes, a String or a file variable");
        }
        throw new AzureBlobConnectorException(operation
                + ": 'content' must be a byte[], String, InputStream or file variable, was "
                + value.getClass().getName());
    }
}

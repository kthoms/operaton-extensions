/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import java.nio.charset.StandardCharsets;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * The content of a downloaded file, returned by {@code webdav-get} as response parameter {@code
 * download}. A connector output mapping cannot store a typed file value directly, so the BPMN picks
 * the representation it needs:
 *
 * <pre>{@code
 * <operaton:outputParameter name="contract">${download.fileValue}</operaton:outputParameter>
 * <operaton:outputParameter name="body">${download.text}</operaton:outputParameter>
 * }</pre>
 *
 * Immutable; the byte array is shared, do not modify it.
 */
public final class WebdavDownload {

    private static final String BINARY = "application/octet-stream";

    private final byte[] bytes;
    private final String fileName;
    private final String contentType;

    public WebdavDownload(byte[] bytes, String fileName, String contentType) {
        this.bytes = bytes;
        this.fileName = fileName;
        this.contentType = contentType == null ? BINARY : contentType;
    }

    /** The raw bytes (stored as a byte-array variable). */
    public byte[] getBytes() {
        return bytes;
    }

    /** The content decoded as UTF-8. */
    public String getText() {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public long getSize() {
        return bytes.length;
    }

    /** The last segment of the remote path. */
    public String getFileName() {
        return fileName;
    }

    /** The content type guessed from the file name; {@code application/octet-stream} if unknown. */
    public String getContentType() {
        return contentType;
    }

    /** A file variable value carrying the content, the file name and the content type. */
    public FileValue getFileValue() {
        return Variables.fileValue(fileName).file(bytes).mimeType(contentType).create();
    }
}

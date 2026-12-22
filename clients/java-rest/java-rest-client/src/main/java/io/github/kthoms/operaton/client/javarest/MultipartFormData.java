/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/**
 * A {@code multipart/form-data} request body, as the generated operations send it (deployments, binary variables, attachments).
 * Text parts are UTF-8; a file part keeps the file name of its {@link BinaryContent}. The body is built in memory.
 */
public final class MultipartFormData {

    private static final byte[] CRLF = {'\r', '\n'};

    private final String boundary = "operaton-" + UUID.randomUUID();
    private final ByteArrayOutputStream body = new ByteArrayOutputStream();

    /**
     * Adds a text field.
     *
     * @throws IllegalArgumentException for a value with an unpaired surrogate
     */
    public MultipartFormData addText(String name, String value) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)
                    && i + 1 < value.length()
                    && Character.isLowSurrogate(value.charAt(i + 1))) {
                i++;
            } else if (Character.isSurrogate(c)) {
                throw new IllegalArgumentException("the value of the field has an unpaired surrogate (U+"
                        + String.format("%04X", (int) c) + " at index " + i
                        + "): UTF-8 has no form for it, so it would arrive as another character");
            }
        }
        start("Content-Disposition: form-data; name=\"" + escape(name) + "\"");
        write(CRLF);
        write(value.getBytes(StandardCharsets.UTF_8));
        write(CRLF);
        return this;
    }

    /** Adds a file field with the file name and media type of {@code content}. */
    public MultipartFormData addFile(String name, BinaryContent content) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(content, "content");
        if (content.getFileName() == null) {
            throw new IllegalArgumentException(
                    "the file for the field '" + name + "' has no file name: the engine keeps it");
        }
        BinaryContent.requireSendableFileName(content.getFileName()); // a name read from an answer is checked again
        start("Content-Disposition: form-data; name=\"" + escape(name) + "\"; filename=\"" + content.getFileName()
                + "\"");
        String type = content.getContentType() == null ? "application/octet-stream" : content.getContentType();
        write(("Content-Type: " + type).getBytes(StandardCharsets.UTF_8));
        write(CRLF);
        write(CRLF);
        write(content.getBytes());
        write(CRLF);
        return this;
    }

    /** The value of the {@code Content-Type} header of the request. */
    public String contentType() {
        return "multipart/form-data; boundary=" + boundary;
    }

    /** The body, closed with the final boundary. */
    public HttpRequest.BodyPublisher publisher() {
        ByteArrayOutputStream closed = new ByteArrayOutputStream();
        closed.writeBytes(body.toByteArray());
        closed.writeBytes(("--" + boundary + "--").getBytes(StandardCharsets.UTF_8));
        closed.writeBytes(CRLF);
        return HttpRequest.BodyPublishers.ofByteArray(closed.toByteArray());
    }

    private void start(String disposition) {
        write(("--" + boundary).getBytes(StandardCharsets.UTF_8));
        write(CRLF);
        write(disposition.getBytes(StandardCharsets.UTF_8));
        write(CRLF);
    }

    private void write(byte[] bytes) {
        body.writeBytes(bytes);
    }

    /** As browsers do (RFC 7578, 4.2): a double quote, CR and LF in a name are percent-encoded. */
    private static String escape(String value) {
        return value.replace("\"", "%22").replace("\r", "%0D").replace("\n", "%0A");
    }
}

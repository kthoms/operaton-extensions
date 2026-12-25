/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;

/** A {@code multipart/form-data} body with one file part and text parts, built in memory. */
record Multipart(String boundary, byte[] body) {

    private static final SecureRandom RANDOM = new SecureRandom();

    static Multipart of(String fileName, String contentType, byte[] content, Map<String, String> fields) {
        byte[] random = new byte[16];
        RANDOM.nextBytes(random);
        String boundary = "----OperatonConfluence" + HexFormat.of().formatHex(random);
        ByteArrayOutputStream out = new ByteArrayOutputStream(content.length + 512);
        for (Map.Entry<String, String> field : fields.entrySet()) {
            write(out, "--" + boundary + "\r\n");
            write(out, "Content-Disposition: form-data; name=\"" + quote(field.getKey()) + "\"\r\n");
            write(out, "Content-Type: text/plain; charset=utf-8\r\n\r\n");
            write(out, field.getValue());
            write(out, "\r\n");
        }
        write(out, "--" + boundary + "\r\n");
        write(out, "Content-Disposition: form-data; name=\"file\"; filename=\"" + quote(fileName) + "\"\r\n");
        write(out, "Content-Type: " + contentType + "\r\n\r\n");
        out.writeBytes(content);
        write(out, "\r\n--" + boundary + "--\r\n");
        return new Multipart(boundary, out.toByteArray());
    }

    String contentType() {
        return "multipart/form-data; boundary=" + boundary;
    }

    /** The value inside a quoted header parameter: quotes, backslashes and line breaks are not allowed to end it early. */
    static String quote(String value) {
        return value.replace("\\", "\\\\")
                .replace("\"", "%22")
                .replace("\r", "%0D")
                .replace("\n", "%0A");
    }

    private static void write(ByteArrayOutputStream out, String text) {
        out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
    }
}

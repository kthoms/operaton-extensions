/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats.internal;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * The one codec for NATS header values. The client library only accepts printable ASCII in a header value (no
 * control characters, no character above 0x7F), so every header value the connector writes goes through here:
 *
 * <ul>
 *   <li>values that come from the connector itself (the process business key, ids, a dead-letter reason) are
 *       {@link #encode(String, int) encoded}: percent-encoding of the UTF-8 bytes of every character outside
 *       printable ASCII, of {@code %} and {@code +} themselves (so that a form decoder such as {@code URLDecoder}, which turns {@code +} into a space, reads the text back exactly) and of leading or trailing spaces. {@link #decode(String)} restores the
 *       exact text, so a consumer can read {@code Operaton-Business-Key} back. A value without such characters is
 *       unchanged.
 *   <li>values that the user supplies ({@code headers} parameter, {@code tracestate}) are only
 *       {@link #requireRepresentable(String, String) checked}: what cannot be written as printable ASCII fails as a
 *       parameter error that names the header, never the value.
 * </ul>
 *
 * Not API.
 */
public final class HeaderValues {

    /** Longest encoded value the connector writes of its own accord; a longer value is cut (at a character). */
    public static final int MAX_ENCODED_LENGTH = 4096;

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private HeaderValues() {}

    /**
     * Encodes a connector-owned value as printable ASCII, see the class documentation.
     *
     * @param value the text; {@code null} stays {@code null}
     * @param maxLength the longest result; a longer text is cut after a whole character, never inside an escape
     */
    public static String encode(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(Math.min(value.length(), maxLength));
        int i = 0;
        while (i < value.length()) {
            int codePoint = value.codePointAt(i);
            int width = Character.charCount(codePoint);
            boolean edge = codePoint == ' ' && (i == 0 || i + width == value.length());
            String chunk;
            if (codePoint >= 0x20 && codePoint <= 0x7E && codePoint != '%' && codePoint != '+' && !edge) {
                chunk = String.valueOf((char) codePoint);
            } else {
                chunk = escape(new String(Character.toChars(codePoint)));
            }
            if (out.length() + chunk.length() > maxLength) {
                break;
            }
            out.append(chunk);
            i += width;
        }
        return out.toString();
    }

    /** {@link #encode(String, int)} with {@link #MAX_ENCODED_LENGTH}. */
    public static String encode(String value) {
        return encode(value, MAX_ENCODED_LENGTH);
    }

    private static String escape(String character) {
        StringBuilder out = new StringBuilder();
        for (byte b : character.getBytes(StandardCharsets.UTF_8)) {
            out.append('%').append(HEX[(b >> 4) & 0xF]).append(HEX[b & 0xF]);
        }
        return out.toString();
    }

    /**
     * Restores the text of an {@link #encode(String, int) encoded} value.
     *
     * @throws IllegalArgumentException when the value is not validly percent-encoded UTF-8
     */
    public static String decode(String encoded) {
        if (encoded == null) {
            return null;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(encoded.length());
        for (int i = 0; i < encoded.length(); i++) {
            char c = encoded.charAt(i);
            if (c == '%') {
                if (i + 2 >= encoded.length()) {
                    throw new IllegalArgumentException("not a percent-encoded header value");
                }
                int high = Character.digit(encoded.charAt(i + 1), 16);
                int low = Character.digit(encoded.charAt(i + 2), 16);
                if (high < 0 || low < 0) {
                    throw new IllegalArgumentException("not a percent-encoded header value");
                }
                bytes.write((high << 4) | low);
                i += 2;
            } else if (c <= 0x7F) {
                bytes.write(c);
            } else {
                throw new IllegalArgumentException("not a percent-encoded header value");
            }
        }
        return Values.decodeUtf8(bytes.toByteArray());
    }

    /** Whether the connector writes the header encoded: names starting with {@code Operaton-} or {@code Dlt-}. */
    public static boolean isConnectorOwned(String headerName) {
        if (headerName == null) {
            return false;
        }
        String lower = headerName.toLowerCase(java.util.Locale.ROOT);
        return lower.startsWith("operaton-") || lower.startsWith("dlt-");
    }

    /** Whether the client library accepts the text as a header value: printable ASCII and tab only. */
    public static boolean isRepresentable(String value) {
        if (value == null) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!(c == '\t' || (c >= 0x20 && c <= 0x7E))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks a user-supplied header value.
     *
     * @throws IllegalArgumentException when the value is {@code null} or not printable ASCII; the message names the
     *     header, never the value
     */
    public static void requireRepresentable(String headerName, String value) {
        if (!isRepresentable(value)) {
            throw new IllegalArgumentException(
                    "NATS publish: header '%s' needs a value of printable ASCII characters (no line breaks, no non-ASCII text; percent-encode such text yourself)"
                            .formatted(headerName));
        }
    }
}

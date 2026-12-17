/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.document;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.apache.tika.detect.EncodingDetector;
import org.apache.tika.metadata.Metadata;

/**
 * Recognises text that is plain printable ASCII in its first bytes and decodes it as UTF-8, which is a superset. The
 * statistical detector that ships with the Tika text module (ICU4J) guesses an EBCDIC charset for short ASCII
 * documents (a one-line text, a small HTML page); this detector runs before it. Bytes outside the printable ASCII
 * range, line breaks and the tab (a NUL byte of UTF-16, an escape byte of ISO-2022, any byte of a legacy 8-bit
 * charset) pass the decision on to the next detector. Stateless.
 */
final class AsciiEncodingDetector implements EncodingDetector {

    private static final long serialVersionUID = 1L;

    /** The number of bytes inspected, Tika's usual mark limit for charset detection. */
    private static final int SAMPLE_BYTES = 8192;

    @Override
    public Charset detect(InputStream input, Metadata metadata) throws IOException {
        input.mark(SAMPLE_BYTES);
        try {
            byte[] sample = input.readNBytes(SAMPLE_BYTES);
            if (sample.length == 0) {
                return null;
            }
            for (byte b : sample) {
                boolean whitespace = b == '\t' || b == '\n' || b == '\r' || b == '\f';
                boolean printable = b >= 0x20 && b <= 0x7E;
                if (!whitespace && !printable) {
                    return null;
                }
            }
            return StandardCharsets.UTF_8;
        } finally {
            input.reset();
        }
    }
}

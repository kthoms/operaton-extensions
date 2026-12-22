/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.apache.tika.metadata.Metadata;
import org.junit.jupiter.api.Test;

class AsciiEncodingDetectorTest {

    private final AsciiEncodingDetector detector = new AsciiEncodingDetector();

    private static InputStream stream(byte[] bytes) {
        return new BufferedInputStream(new ByteArrayInputStream(bytes));
    }

    @Test
    void printableAsciiWithLineBreaksAndTabsIsUtf8() throws IOException {
        byte[] text = "hello \t world\r\nline 2\f".getBytes(StandardCharsets.US_ASCII);

        assertThat(detector.detect(stream(text), new Metadata())).isEqualTo(StandardCharsets.UTF_8);
    }

    @Test
    void anyOtherByteLeavesTheDecisionToTheNextDetector() throws IOException {
        assertThat(detector.detect(stream(new byte[] {'a', (byte) 0xFC}), new Metadata()))
                .isNull();
        assertThat(detector.detect(stream(new byte[] {'a', 0}), new Metadata())).isNull();
        assertThat(detector.detect(stream(new byte[] {'a', 0x1B}), new Metadata()))
                .isNull();
        assertThat(detector.detect(stream(new byte[] {'a', 0x7F}), new Metadata()))
                .isNull();
        assertThat(detector.detect(stream(new byte[0]), new Metadata())).isNull();
    }

    @Test
    void theStreamIsLeftAtItsStart() throws IOException {
        InputStream in = stream("abc".getBytes(StandardCharsets.US_ASCII));

        detector.detect(in, new Metadata());

        assertThat(in.readAllBytes()).isEqualTo("abc".getBytes(StandardCharsets.US_ASCII));
    }
}

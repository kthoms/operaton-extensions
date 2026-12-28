/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ftp.BoundedControlReader.ControlLimitException;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import org.junit.jupiter.api.Test;

/**
 * The bound follows Commons Net's notion of a line (CR LF only) and of the end of a reply (see the class comment of
 * {@link BoundedControlReader}), so a stream that Commons Net would keep collecting never gets past the limits.
 */
class BoundedControlReaderTest {

    private static void consume(String stream) throws IOException {
        try (Reader reader = BoundedControlReader.bound(new StringReader(stream))) {
            char[] buffer = new char[4096];
            while (reader.read(buffer, 0, buffer.length) != -1) {
                // everything is read: the bound throws
            }
        }
    }

    private static void failsWith(String stream, String limit) {
        assertThatThrownBy(() -> consume(stream))
                .isInstanceOf(ControlLimitException.class)
                .hasMessageContaining(limit);
    }

    @Test
    void normalRepliesPassAndEveryRepliesCountsFromZero() throws IOException {
        consume("220 ready\r\n");
        consume("211-Features\r\n UTF8\r\n MLST\r\n211 End\r\n");
        consume("226Text without a dash\r\n".repeat(5000));
        consume("200 ok\r\n".repeat(5000));
        consume("211-a\r\n b\r\n211 end\r\n".repeat(2000));
        // a continuation that does not start with a digit, and a short one, belong to the reply
        consume("211-a\r\ntext\r\nab\r\n211 end\r\n");
    }

    @Test
    void aReplyMayHaveExactlyTheMostLinesAndNotOneMore() throws IOException {
        consume("220-x\r\n".repeat(999) + "220 x\r\n");
        failsWith("220-x\r\n".repeat(1000) + "220 x\r\n", "more than 1000 lines");
    }

    @Test
    void aLineMayHaveExactlyTheMostCharactersAndNotOneMore() throws IOException {
        consume("220 " + "x".repeat(8192 - 4) + "\r\n");
        failsWith("220 " + "x".repeat(8192 - 3) + "\r\n", "more than 8192 characters");
    }

    @Test
    void aBareLineFeedDoesNotEndALine() {
        failsWith("220 x\n".repeat(100_000), "more than 8192 characters");
    }

    @Test
    void aBareCarriageReturnDoesNotEndALine() {
        failsWith("220 x\r".repeat(100_000), "more than 8192 characters");
    }

    @Test
    void aNumberAloneIsAContinuationAfterADashLine() {
        failsWith("220-x\r\n" + "220\r\n".repeat(5000), "more than 1000 lines");
        failsWith("220-x\r\n" + "2200\r\n".repeat(1) + "220-y\r\n".repeat(5000), "more than 1000 lines");
    }

    @Test
    void aReplyAboveTheCharacterCapFailsEvenWithinTheLineLimits() {
        String line = "220-" + "x".repeat(7000) + "\r\n";
        failsWith(line.repeat(200), "more than 1048576 characters");
    }
}

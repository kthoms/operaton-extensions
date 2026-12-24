/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.FilterReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.Socket;
import org.apache.commons.net.io.CRLFLineReader;

/**
 * Bounds what is read from the control connection: Commons Net reads a reply line until it sees a line end and a
 * multi-line reply until its last line, both without any limit, so a hostile or broken server could make the engine
 * collect text until its memory is gone. A line of more than {@value #MAX_LINE_LENGTH} characters, or more than
 * {@value #MAX_CONTINUATION_LINES} lines of one reply without its last line, fails the read with a
 * {@link ControlLimitException}; the session is then unusable. The limit sits below the line reader, so the welcome
 * message and the reply to {@code AUTH TLS} are bounded too.
 */
final class BoundedControlReader extends FilterReader {

    static final int MAX_LINE_LENGTH = 8192;
    static final int MAX_CONTINUATION_LINES = 1000;

    /** A reply that exceeds the limits; its message is ours and never holds text of the server. */
    static final class ControlLimitException extends IOException {
        private static final long serialVersionUID = 1L;

        ControlLimitException(String message) {
            super(message);
        }
    }

    private int lineLength;
    private int continuationLines;
    private final char[] start = new char[4];

    private BoundedControlReader(Reader in) {
        super(in);
    }

    /** The reader of the control connection of {@code socket}, bounded, with the line handling of Commons Net. */
    static CRLFLineReader over(Socket socket, String encoding) throws IOException {
        return new CRLFLineReader(new BoundedControlReader(new InputStreamReader(socket.getInputStream(), encoding)));
    }

    /** The bounded characters of the control connection of {@code socket}. */
    static Reader overSocket(Socket socket, String encoding) throws IOException {
        return new BoundedControlReader(new InputStreamReader(socket.getInputStream(), encoding));
    }

    /** Bounds a reader that a caller of Commons Net passed in. */
    static Reader bound(Reader reader) {
        return reader == null || reader instanceof BoundedControlReader ? reader : new BoundedControlReader(reader);
    }

    @Override
    public int read() throws IOException {
        char[] one = new char[1];
        return read(one, 0, 1) == -1 ? -1 : one[0];
    }

    @Override
    public int read(char[] buffer, int offset, int length) throws IOException {
        int count = in.read(buffer, offset, length);
        for (int i = 0; i < count; i++) {
            char c = buffer[offset + i];
            if (c == '\n') {
                if (isLastLine()) {
                    continuationLines = 0;
                } else if (++continuationLines > MAX_CONTINUATION_LINES) {
                    throw new ControlLimitException(
                            "the server sent a reply of more than " + MAX_CONTINUATION_LINES + " lines");
                }
                lineLength = 0;
            } else {
                if (++lineLength > MAX_LINE_LENGTH) {
                    throw new ControlLimitException(
                            "the server sent a reply line of more than " + MAX_LINE_LENGTH + " characters");
                }
                if (lineLength <= start.length) {
                    start[lineLength - 1] = c;
                }
            }
        }
        return count;
    }

    /** {@code NNN } (three digits and a blank) or {@code NNN} alone: the last line of a reply. */
    private boolean isLastLine() {
        if (lineLength < 3
                || !Character.isDigit(start[0])
                || !Character.isDigit(start[1])
                || !Character.isDigit(start[2])) {
            return false;
        }
        // the line ends with CR before LF: it is the line without it that is measured
        return lineLength <= 4 || start[3] == ' ';
    }
}

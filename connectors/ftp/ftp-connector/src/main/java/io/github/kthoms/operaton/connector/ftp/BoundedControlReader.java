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
 * collect text until its memory is gone. This reader follows Commons Net's own idea of a line and of the end of a
 * reply (Commons Net 3.13: {@code CRLFLineReader} ends a line only at CR LF, a bare LF or CR is part of the line;
 * {@code FTP.getReply} treats a reply as multi-line when its first line is longer than 3 characters with {@code -}
 * as the fourth, and reads on while a line is not longer than 3 characters, has {@code -} as its fourth character or
 * does not start with a digit), so the bound never resets where Commons Net goes on reading. Limits: a line of more
 * than {@value #MAX_LINE_LENGTH} characters, more than {@value #MAX_REPLY_LINES} lines or more than
 * {@value #MAX_REPLY_CHARACTERS} characters in one reply fail the read with a {@link ControlLimitException}; the
 * session is then unusable. The limit sits below the line reader, so the welcome message and the reply to
 * {@code AUTH TLS} are bounded too.
 */
final class BoundedControlReader extends FilterReader {

    static final int MAX_LINE_LENGTH = 8192;
    static final int MAX_REPLY_LINES = 1000;
    static final int MAX_REPLY_CHARACTERS = 1024 * 1024;

    /** A reply that exceeds the limits; its message is ours and never holds text of the server. */
    static final class ControlLimitException extends IOException {
        private static final long serialVersionUID = 1L;

        ControlLimitException(String message) {
            super(message);
        }
    }

    private int lineChars;
    private boolean afterCr;
    private final char[] start = new char[4];
    private int replyLines;
    private int replyChars;
    private boolean multiLine;

    private BoundedControlReader(Reader in) {
        super(in);
    }

    /** The bounded characters of the control connection of {@code socket}. */
    static Reader overSocket(Socket socket, String encoding) throws IOException {
        return new BoundedControlReader(new InputStreamReader(socket.getInputStream(), encoding));
    }

    /** The reader of the control connection of {@code socket}, bounded, with the line handling of Commons Net. */
    static CRLFLineReader over(Socket socket, String encoding) throws IOException {
        return new CRLFLineReader(overSocket(socket, encoding));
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
            accept(buffer[offset + i]);
        }
        return count;
    }

    /** Skipping would pass characters the bound has not seen; Commons Net does not use it on the control reader. */
    @Override
    public long skip(long n) {
        throw new UnsupportedOperationException("not supported: skipping would bypass the bound");
    }

    @Override
    public boolean markSupported() {
        return false;
    }

    @Override
    public void mark(int readAheadLimit) {
        throw new UnsupportedOperationException("not supported: marking would bypass the bound");
    }

    private void accept(char c) throws ControlLimitException {
        if (++replyChars > MAX_REPLY_CHARACTERS) {
            throw new ControlLimitException(
                    "the server sent a reply of more than " + MAX_REPLY_CHARACTERS + " characters");
        }
        if (c == '\n' && afterCr) {
            endOfLine(lineChars - 1);
            lineChars = 0;
            afterCr = false;
            return;
        }
        afterCr = c == '\r';
        // a CR may be the first half of the line end: it is the one character past the limit that is allowed
        if (++lineChars > MAX_LINE_LENGTH && !(lineChars == MAX_LINE_LENGTH + 1 && c == '\r')) {
            throw new ControlLimitException(
                    "the server sent a reply line of more than " + MAX_LINE_LENGTH + " characters");
        }
        if (lineChars <= start.length) {
            start[lineChars - 1] = c;
        }
    }

    /** @param length the length of the line without its CR LF, as Commons Net sees it */
    private void endOfLine(int length) throws ControlLimitException {
        if (++replyLines > MAX_REPLY_LINES) {
            throw new ControlLimitException("the server sent a reply of more than " + MAX_REPLY_LINES + " lines");
        }
        boolean fourthIsDash = length > 3 && start[3] == '-';
        if (replyLines == 1) {
            multiLine = fourthIsDash;
        } else if (length > 3 && !fourthIsDash && Character.isDigit(start[0])) {
            multiLine = false;
        }
        if (!multiLine) {
            replyLines = 0;
            replyChars = 0;
        }
    }
}

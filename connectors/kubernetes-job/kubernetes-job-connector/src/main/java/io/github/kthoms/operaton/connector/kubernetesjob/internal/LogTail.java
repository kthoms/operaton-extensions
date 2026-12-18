/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobConnectorException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Keeps the end of a log: the last characters of a stream, read with a fixed memory bound. Stateless. Not API.
 */
final class LogTail {

    /** The most bytes read from one log stream; a log beyond it fails the read instead of filling the heap. */
    static final long MAX_READ_BYTES = 4L * 1024 * 1024;

    private LogTail() {}

    /**
     * Reads the stream and returns its last {@code chars} characters.
     *
     * @throws KubernetesJobConnectorException when the stream is longer than {@code maxReadBytes}
     */
    static String read(InputStream in, int chars, long maxReadBytes, String what) throws IOException {
        // a character takes up to four bytes in UTF-8; keep enough bytes for the last `chars` characters
        int capacity = Math.toIntExact(Math.min((long) chars * 4 + 4, Integer.MAX_VALUE - 8));
        byte[] ring = new byte[capacity];
        int start = 0;
        int size = 0;
        long total = 0;
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxReadBytes) {
                throw new KubernetesJobConnectorException(
                        "The log of " + what + " has more than " + maxReadBytes + " bytes within the requested lines");
            }
            for (int i = 0; i < read; i++) {
                if (size < capacity) {
                    ring[(start + size) % capacity] = buffer[i];
                    size++;
                } else {
                    ring[start] = buffer[i];
                    start = (start + 1) % capacity;
                }
            }
        }
        byte[] bytes = new byte[size];
        for (int i = 0; i < size; i++) {
            bytes[i] = ring[(start + i) % capacity];
        }
        int from = 0;
        if (size == capacity) {
            // the ring may begin inside a multi-byte character: skip its continuation bytes
            while (from < size && (bytes[from] & 0xC0) == 0x80) {
                from++;
            }
        }
        String text = new String(bytes, from, size - from, StandardCharsets.UTF_8);
        if (text.length() <= chars) {
            return text;
        }
        int cut = text.length() - chars;
        if (Character.isLowSurrogate(text.charAt(cut))) {
            cut++;
        }
        return text.substring(cut);
    }
}

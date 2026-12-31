/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.internal;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import org.apache.solr.client.solrj.response.JavaBinResponseParser;
import org.apache.solr.common.util.NamedList;

/**
 * Reads Solr's javabin answers through a byte cap (SEC-10): an answer larger than the cap fails with
 * {@link ResponseTooLargeException} instead of being loaded into the engine's memory.
 *
 * <p>The parser declares no content types on purpose. SolrJ reads the whole body of an answer whose content type the
 * parser does not declare into memory, without a limit, to put it into its error message; with no declared type it
 * hands every answer to this parser, where the cap applies. An answer that is not javabin (an HTML page of a proxy, for
 * example) then fails in the javabin decoder. Stateless; thread-safe.
 */
final class CappedResponseParser extends JavaBinResponseParser {

    private final long maxBytes;

    CappedResponseParser(long maxBytes) {
        this.maxBytes = maxBytes;
    }

    @Override
    public NamedList<Object> processResponse(InputStream body, String encoding) throws IOException {
        return super.processResponse(new CappedStream(body, maxBytes), encoding);
    }

    @Override
    public Set<String> getContentTypes() {
        return Set.of();
    }

    /** Thrown when an answer exceeds the cap. */
    static final class ResponseTooLargeException extends IOException {

        private static final long serialVersionUID = 1L;

        ResponseTooLargeException(long maxBytes) {
            super("the answer is larger than max-response-bytes (" + maxBytes + " bytes)");
        }
    }

    /** Counts the bytes read and fails once more than the cap have arrived. */
    private static final class CappedStream extends FilterInputStream {

        private final long maxBytes;
        private long read;

        CappedStream(InputStream in, long maxBytes) {
            super(in);
            this.maxBytes = maxBytes;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = super.read(buffer, offset, length);
            if (n > 0) {
                count(n);
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long skipped = super.skip(n);
            if (skipped > 0) {
                count(skipped);
            }
            return skipped;
        }

        private void count(long n) throws ResponseTooLargeException {
            read += n;
            if (read > maxBytes) {
                throw new ResponseTooLargeException(maxBytes);
            }
        }
    }
}

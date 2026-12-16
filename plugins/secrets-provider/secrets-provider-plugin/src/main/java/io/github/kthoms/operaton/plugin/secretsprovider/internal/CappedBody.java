/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Copied from connectors/pagerduty (PagerDutyClient.CappedBody) of this repository.
 * Changed: the body completes before the rest is cancelled (an HTTP/2 stream reset failed the exchange).
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/**
 * Collects the first {@code keep} bytes of a body, then cancels the rest of it, so an answer of any size is
 * read with a bounded amount of memory.
 */
final class CappedBody implements HttpResponse.BodySubscriber<byte[]> {

    /** The largest cap: the cap plus the one byte that shows an over-size must still fit an array. */
    static final int MAX_CAP = Integer.MAX_VALUE - 9;

    private final int keep;
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final CompletableFuture<byte[]> result = new CompletableFuture<>();
    private Flow.Subscription subscription;

    CappedBody(int keep) {
        this.keep = keep;
    }

    /**
     * A body handler that reads at most {@code max} bytes plus one (the extra byte shows that the answer is
     * over the cap). An announced {@code Content-Length} above {@code max} yields a one-byte read, so the
     * over-size is detected without reading the body.
     *
     * @param max the cap in bytes, from 1 to {@link #MAX_CAP}
     * @return the handler
     * @throws IllegalArgumentException when {@code max} is outside that range
     */
    static HttpResponse.BodyHandler<byte[]> handler(int max) {
        if (max < 1 || max > MAX_CAP) {
            throw new IllegalArgumentException("the cap must be between 1 and " + MAX_CAP + ", was " + max);
        }
        return info -> {
            long announced = announced(info.headers());
            return new CappedBody(announced > max ? 1 : max + 1);
        };
    }

    /**
     * Tells whether the answer is over the cap, by its announced length or by the bytes read.
     *
     * @param response the answer read with {@link #handler(int)}
     * @param max the cap in bytes
     * @return {@code true} when the answer is larger than {@code max}
     */
    static boolean exceeds(HttpResponse<byte[]> response, int max) {
        return announced(response) > max || response.body().length > max;
    }

    /**
     * The announced {@code Content-Length} of the answer.
     *
     * @param response the answer
     * @return the length, or -1 when not announced
     */
    static long announced(HttpResponse<byte[]> response) {
        return announced(response.headers());
    }

    /**
     * The announced {@code Content-Length}; a value that is not a number counts as not announced, so the
     * body is read (and capped) instead of the call failing with a {@link NumberFormatException}.
     */
    private static long announced(HttpHeaders headers) {
        try {
            return headers.firstValueAsLong("Content-Length").orElse(-1);
        } catch (NumberFormatException malformed) {
            // not announced: the cap on the bytes actually read still applies
            return -1;
        }
    }

    /**
     * Describes the over-size for an exception message: the cap and the announced size when known.
     *
     * @param response the answer
     * @param max the cap in bytes
     * @return for example {@code "is larger than the allowed 65536 bytes (announced: 70000 bytes)"}
     */
    static String describeExcess(HttpResponse<byte[]> response, int max) {
        long announced = announced(response);
        return "is larger than the allowed " + max + " bytes"
                + (announced >= 0 ? " (announced: " + announced + " bytes)" : "");
    }

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
        this.subscription = subscription;
        subscription.request(Long.MAX_VALUE);
    }

    @Override
    public void onNext(List<ByteBuffer> buffers) {
        for (ByteBuffer buffer : buffers) {
            int take = Math.min(buffer.remaining(), keep - bytes.size());
            if (take > 0) {
                byte[] chunk = new byte[take];
                buffer.get(chunk);
                bytes.write(chunk, 0, take);
            }
        }
        if (bytes.size() >= keep) {
            // complete first: over HTTP/2 the cancel resets the stream, and the exchange must already have its body
            result.complete(bytes.toByteArray());
            subscription.cancel();
        }
    }

    @Override
    public void onError(Throwable failure) {
        result.completeExceptionally(failure);
    }

    @Override
    public void onComplete() {
        result.complete(bytes.toByteArray());
    }

    @Override
    public CompletionStage<byte[]> getBody() {
        return result;
    }
}

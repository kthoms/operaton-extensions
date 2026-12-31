/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Copied from connectors/opensearch (internal/CappedBody.java) of this repository, which copied it from
 * connectors/pagerduty (PagerDutyClient.CappedBody).
 */
package io.github.kthoms.operaton.connector.couchdb.internal;

import java.io.ByteArrayOutputStream;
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
     * @param max the cap in bytes
     * @return the handler
     */
    static HttpResponse.BodyHandler<byte[]> handler(int max) {
        if (max < 1 || max > Integer.MAX_VALUE - 9) {
            throw new IllegalArgumentException(
                    "max must be between 1 and " + (Integer.MAX_VALUE - 9) + ", but is " + max);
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

    private static long announced(java.net.http.HttpHeaders headers) {
        try {
            return headers.firstValueAsLong("Content-Length").orElse(-1);
        } catch (NumberFormatException e) {
            // an unparsable Content-Length is not an announcement; the bytes read still decide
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
            subscription.cancel();
            result.complete(bytes.toByteArray());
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

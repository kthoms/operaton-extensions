/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/**
 * Reads an answer into a byte array of at most {@code maxBytes} and stops reading, cancelling the
 * transfer, as soon as the limit is passed; a success answer that declares a larger {@code
 * Content-Length} is refused before its first byte is read. Because it is a body handler, the read
 * is part of the future that the caller bounds with its deadline. The body of an answer that is not
 * a success (2xx) is never used: at most {@value #ERROR_BODY_BYTES} bytes of it are read and the
 * rest is dropped without failing. Not API.
 */
public final class BoundedBodyHandler implements HttpResponse.BodyHandler<byte[]> {

    /** How much of the body of a failure answer is read before the rest is dropped. */
    public static final int ERROR_BODY_BYTES = 16 * 1024;

    /** The answer was larger than the limit. */
    public static final class TooLarge extends RuntimeException {

        private static final long serialVersionUID = 1L;

        TooLarge() {
            super("the answer is larger than the limit", null, false, false);
        }
    }

    private final long maxBytes;

    public BoundedBodyHandler(long maxBytes) {
        this.maxBytes = maxBytes;
    }

    @Override
    public HttpResponse.BodySubscriber<byte[]> apply(HttpResponse.ResponseInfo info) {
        boolean success = info.statusCode() >= 200 && info.statusCode() < 300;
        long declared = info.headers().firstValueAsLong("Content-Length").orElse(-1L);
        if (success && declared > maxBytes) {
            return new Subscriber(0, true);
        }
        return new Subscriber(success ? maxBytes : ERROR_BODY_BYTES, success);
    }

    private static final class Subscriber implements HttpResponse.BodySubscriber<byte[]> {

        private final long limit;
        private final boolean failWhenExceeded;
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private Flow.Subscription subscription;
        private long total;

        Subscriber(long limit, boolean failWhenExceeded) {
            this.limit = limit;
            this.failWhenExceeded = failWhenExceeded;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            if (limit == 0 && failWhenExceeded) {
                subscription.cancel();
                result.completeExceptionally(new TooLarge());
                return;
            }
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            if (result.isDone()) {
                return;
            }
            for (ByteBuffer buffer : buffers) {
                int size = buffer.remaining();
                if (total + size > limit) {
                    subscription.cancel();
                    if (failWhenExceeded) {
                        result.completeExceptionally(new TooLarge());
                    } else {
                        result.complete(out.toByteArray());
                    }
                    return;
                }
                byte[] chunk = new byte[size];
                buffer.get(chunk);
                out.writeBytes(chunk);
                total += size;
            }
        }

        @Override
        public void onError(Throwable throwable) {
            result.completeExceptionally(throwable);
        }

        @Override
        public void onComplete() {
            result.complete(out.toByteArray());
        }
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/**
 * A response body subscriber that stops reading at a byte limit, so an answer of any size never
 * fills the heap. Strict mode fails the body when the limit is exceeded; lenient mode keeps what fits
 * and also completes normally when the stream breaks, so a caller that already holds the status of
 * a confirmed call can tell a broken body from a failed call. Not API.
 */
final class BoundedBody implements HttpResponse.BodySubscriber<BoundedBody.Body> {

    /** What was read: the bytes, whether the limit cut it short and the failure that broke the stream. */
    record Body(byte[] bytes, boolean tooLarge, Throwable failure) {}

    private final int limit;
    private final boolean strict;
    private final CompletableFuture<Body> result = new CompletableFuture<>();
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    private Flow.Subscription subscription;
    private boolean done;

    BoundedBody(int limit, boolean strict) {
        this.limit = limit;
        this.strict = strict;
    }

    @Override
    public CompletionStage<Body> getBody() {
        return result;
    }

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
        this.subscription = subscription;
        subscription.request(Long.MAX_VALUE);
    }

    @Override
    public void onNext(List<ByteBuffer> items) {
        if (done) {
            return;
        }
        for (ByteBuffer item : items) {
            int size = item.remaining();
            int room = limit - buffer.size();
            if (size > room) {
                byte[] part = new byte[room];
                item.get(part);
                buffer.write(part, 0, room);
                done = true;
                subscription.cancel();
                if (strict) {
                    result.completeExceptionally(new InfluxdbException("the answer exceeds max-response-bytes (" + limit
                            + " bytes); narrow the query with limit() or raise the setting"));
                } else {
                    result.complete(new Body(buffer.toByteArray(), true, null));
                }
                return;
            }
            byte[] part = new byte[size];
            item.get(part);
            buffer.write(part, 0, size);
        }
    }

    @Override
    public void onError(Throwable throwable) {
        if (done) {
            return;
        }
        done = true;
        if (strict) {
            result.completeExceptionally(throwable);
        } else {
            result.complete(new Body(buffer.toByteArray(), false, throwable));
        }
    }

    @Override
    public void onComplete() {
        if (done) {
            return;
        }
        done = true;
        result.complete(new Body(buffer.toByteArray(), false, null));
    }
}

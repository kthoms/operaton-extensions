/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The reader that caps an answer: a malformed {@code Content-Length} is not announced, and its own cap is bounded. */
class CappedBodyTest {

    private static final int CAP = 2048;

    @Test
    void aMalformedContentLengthIsNotAnnouncedInsteadOfFailingWithANumberFormatException() throws Exception {
        java.net.http.HttpResponse.BodySubscriber<byte[]> subscriber = CappedBody.handler(CAP)
                .apply(new java.net.http.HttpResponse.ResponseInfo() {
                    @Override
                    public int statusCode() {
                        return 200;
                    }

                    @Override
                    public java.net.http.HttpHeaders headers() {
                        return java.net.http.HttpHeaders.of(
                                java.util.Map.of("Content-Length", java.util.List.of("not-a-number")), (k, v) -> true);
                    }

                    @Override
                    public java.net.http.HttpClient.Version version() {
                        return java.net.http.HttpClient.Version.HTTP_1_1;
                    }
                });
        subscriber.onSubscribe(new java.util.concurrent.Flow.Subscription() {
            @Override
            public void request(long n) {}

            @Override
            public void cancel() {}
        });
        subscriber.onNext(java.util.List.of(java.nio.ByteBuffer.wrap(new byte[CAP + 10])));

        assertThat(subscriber.getBody().toCompletableFuture().get()).hasSize(CAP + 1);
    }

    @Test
    void theCapOfTheReaderItselfIsBounded() {
        assertThatThrownBy(() -> CappedBody.handler(Integer.MAX_VALUE - 8))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("2147483638");
        assertThat(CappedBody.handler(Integer.MAX_VALUE - 9)).isNotNull();
    }
}

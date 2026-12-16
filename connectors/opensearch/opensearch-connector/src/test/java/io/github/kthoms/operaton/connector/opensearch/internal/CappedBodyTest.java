/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import org.junit.jupiter.api.Test;

/** The size cap of {@link CappedBody}: its bounds, the announced length and the bytes read. */
class CappedBodyTest {

    private static HttpResponse.ResponseInfo info(String contentLength) {
        HttpHeaders headers = contentLength == null
                ? HttpHeaders.of(Map.of(), (a, b) -> true)
                : HttpHeaders.of(Map.of("Content-Length", List.of(contentLength)), (a, b) -> true);
        return new HttpResponse.ResponseInfo() {
            @Override
            public int statusCode() {
                return 200;
            }

            @Override
            public HttpHeaders headers() {
                return headers;
            }

            @Override
            public HttpClient.Version version() {
                return HttpClient.Version.HTTP_1_1;
            }
        };
    }

    private static byte[] read(HttpResponse.BodyHandler<byte[]> handler, String contentLength, String body)
            throws Exception {
        HttpResponse.BodySubscriber<byte[]> subscriber = handler.apply(info(contentLength));
        subscriber.onSubscribe(new java.util.concurrent.Flow.Subscription() {
            @Override
            public void request(long n) {}

            @Override
            public void cancel() {}
        });
        subscriber.onNext(List.of(ByteBuffer.wrap(body.getBytes(StandardCharsets.UTF_8))));
        subscriber.onComplete();
        CompletionStage<byte[]> stage = subscriber.getBody();
        return stage.toCompletableFuture().get();
    }

    @Test
    void theCapIsBounded() {
        assertThatThrownBy(() -> CappedBody.handler(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CappedBody.handler(Integer.MAX_VALUE - 8))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(CappedBody.handler(Integer.MAX_VALUE - 9)).isNotNull();
        assertThat(CappedBody.handler(1)).isNotNull();
    }

    @Test
    void aMalformedContentLengthIsNotAnAnnouncementAndTheBytesDecide() throws Exception {
        assertThat(read(CappedBody.handler(10), "abc", "0123456789")).hasSize(10);
        assertThat(read(CappedBody.handler(10), "abc", "0123456789X")).hasSize(11);
    }

    @Test
    void anAnnouncedLengthOverTheCapReadsOneByte() throws Exception {
        assertThat(read(CappedBody.handler(10), "11", "0123456789X")).hasSize(1);
    }
}

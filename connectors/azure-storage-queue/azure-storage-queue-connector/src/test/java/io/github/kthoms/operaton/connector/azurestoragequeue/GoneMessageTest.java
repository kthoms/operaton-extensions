/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import static org.assertj.core.api.Assertions.assertThat;

import com.azure.core.http.HttpHeaders;
import com.azure.core.http.HttpMethod;
import com.azure.core.http.HttpRequest;
import com.azure.core.http.HttpResponse;
import com.azure.storage.queue.models.QueueStorageException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Which service answers mean "the message is gone" (a delete or release of it is then a success). */
class GoneMessageTest {

    private static QueueStorageException answer(int status, String errorCode) {
        HttpHeaders headers = new HttpHeaders();
        if (errorCode != null) {
            headers.set("x-ms-error-code", errorCode);
        }
        HttpResponse response = new HttpResponse(new HttpRequest(HttpMethod.DELETE, "http://localhost/q")) {
            @Override
            public int getStatusCode() {
                return status;
            }

            @Override
            public String getHeaderValue(String name) {
                return headers.getValue(name);
            }

            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }

            @Override
            public Flux<ByteBuffer> getBody() {
                return Flux.empty();
            }

            @Override
            public Mono<byte[]> getBodyAsByteArray() {
                return Mono.just(new byte[0]);
            }

            @Override
            public Mono<String> getBodyAsString() {
                return Mono.just("");
            }

            @Override
            public Mono<String> getBodyAsString(Charset charset) {
                return Mono.just("");
            }
        };
        return new QueueStorageException("x", response, null);
    }

    @Test
    void onlyTheCodesOfAVanishedMessageAreGone() {
        assertThat(QueueConnection.isGone(answer(404, "MessageNotFound"))).isTrue();
        assertThat(QueueConnection.isGone(answer(404, "PopReceiptMismatch"))).isTrue();
        // the queue is missing, a proxy answered, or the code is unknown: failures
        assertThat(QueueConnection.isGone(answer(404, "QueueNotFound"))).isFalse();
        assertThat(QueueConnection.isGone(answer(404, null))).isFalse();
        assertThat(QueueConnection.isGone(answer(500, null))).isFalse();
        assertThat(QueueConnection.isGone(new IllegalStateException("x"))).isFalse();
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch.internal;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLSession;

/** Deterministic stand-ins for the race between the end of an exchange and its deadline. */
final class ExchangeRaces {

    private ExchangeRaces() {}

    /** A complete answer with status 200. */
    static HttpResponse<String> answer() {
        return new HttpResponse<>() {
            @Override
            public int statusCode() {
                return 200;
            }

            @Override
            public HttpRequest request() {
                return HttpRequest.newBuilder(uri()).build();
            }

            @Override
            public Optional<HttpResponse<String>> previousResponse() {
                return Optional.empty();
            }

            @Override
            public HttpHeaders headers() {
                return HttpHeaders.of(Map.of(), (name, value) -> true);
            }

            @Override
            public String body() {
                return "done";
            }

            @Override
            public Optional<SSLSession> sslSession() {
                return Optional.empty();
            }

            @Override
            public URI uri() {
                return URI.create("http://localhost/");
            }

            @Override
            public HttpClient.Version version() {
                return HttpClient.Version.HTTP_1_1;
            }
        };
    }

    /**
     * An exchange that finishes at the very moment its deadline passes: the wait reports a timeout, but the
     * future is complete (with the answer, or with {@code failure}) by the time the caller reacts to it.
     */
    static final class CompletesAtTheDeadline extends CompletableFuture<HttpResponse<String>> {
        private final IOException failure;

        CompletesAtTheDeadline(IOException failure) {
            this.failure = failure;
        }

        @Override
        public HttpResponse<String> get(long timeout, TimeUnit unit) throws TimeoutException {
            if (failure == null) {
                complete(answer());
            } else {
                completeExceptionally(failure);
            }
            throw new TimeoutException("the deadline passed at the moment the exchange completed");
        }
    }
}

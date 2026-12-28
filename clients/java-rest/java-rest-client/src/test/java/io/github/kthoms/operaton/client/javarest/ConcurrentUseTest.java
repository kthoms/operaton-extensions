/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.client.javarest.api.VersionApi;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What several threads see when they use clients that share a builder, one client, or a configuration. */
class ConcurrentUseTest {

    private StubServer stub;

    @BeforeEach
    void start() {
        stub = new StubServer();
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    @Test
    void clientsThatShareOneBuilderEachKeepTheirOwnConnectTimeoutWhenTheyAreBuiltAtTheSameTime() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            AtomicInteger wrong = new AtomicInteger();
            for (int round = 0; round < 2000; round++) {
                HttpClient.Builder shared = HttpClient.newBuilder();
                ApiClient a = OperatonClientConfig.builder()
                        .baseUrl(stub.baseUrl())
                        .connectTimeout(Duration.ofSeconds(1))
                        .httpClientBuilder(shared)
                        .build()
                        .apiClient();
                ApiClient b = OperatonClientConfig.builder()
                        .baseUrl(stub.baseUrl())
                        .connectTimeout(Duration.ofSeconds(2))
                        .httpClientBuilder(shared)
                        .build()
                        .apiClient();
                CyclicBarrier barrier = new CyclicBarrier(2);
                Future<Duration> fa = pool.submit(() -> {
                    barrier.await();
                    return a.getHttpClient().connectTimeout().orElseThrow();
                });
                Future<Duration> fb = pool.submit(() -> {
                    barrier.await();
                    return b.getHttpClient().connectTimeout().orElseThrow();
                });
                if (!fa.get().equals(Duration.ofSeconds(1)) || !fb.get().equals(Duration.ofSeconds(2))) {
                    wrong.incrementAndGet();
                }
            }
            assertThat(wrong)
                    .as("rounds in which a client got the connect timeout of the other")
                    .hasValue(0);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theMapperIsNeverNullWhileAnotherThreadReplacesItAndReadsOfTheFirstUseAreSafe() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            ApiClient client = stub.apiClient();
            AtomicInteger missing = new AtomicInteger();
            CyclicBarrier barrier = new CyclicBarrier(2);
            Future<?> setter = pool.submit(() -> {
                barrier.await();
                for (int i = 0; i < 100_000; i++) {
                    client.setObjectMapper(new ObjectMapper());
                }
                return null;
            });
            Future<?> getter = pool.submit(() -> {
                barrier.await();
                for (int i = 0; i < 100_000; i++) {
                    if (client.getObjectMapper() == null) {
                        missing.incrementAndGet();
                    }
                }
                return null;
            });
            setter.get();
            getter.get();
            assertThat(missing).hasValue(0);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theCredentialsOfAConfigurationAreTheOnesItWasBuiltWithWhateverHappensToItsBuilderLater() throws Exception {
        stub.answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\"}"));
        OperatonClientConfig.Builder builder = OperatonClientConfig.builder().baseUrl(stub.baseUrl());
        ApiClient client = builder.bearerToken("first-token").build().apiClient();
        VersionApi api = new VersionApi(client);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> calls = new ArrayList<>();
            CyclicBarrier barrier = new CyclicBarrier(5);
            for (int t = 0; t < 4; t++) {
                calls.add(pool.submit(() -> {
                    barrier.await();
                    for (int i = 0; i < 50; i++) {
                        api.getRestAPIVersion();
                    }
                    return null;
                }));
            }
            barrier.await();
            for (int i = 0; i < 200; i++) {
                builder.bearerToken(i % 2 == 0 ? "other" : "x"); // the builder is reused while calls run
            }
            for (Future<?> call : calls) {
                call.get();
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(stub.requests).hasSize(200);
        assertThat(stub.requests)
                .allSatisfy(r -> assertThat(r.header("Authorization")).isEqualTo("Bearer first-token"));
    }

    @Test
    void theReaderThreadDoesNotKeepTheContextClassLoaderOfTheCaller() throws Exception {
        VersionApi api = new VersionApi(stub.apiClient());
        ClassLoader before = Thread.currentThread().getContextClassLoader();
        try (java.net.URLClassLoader application = new java.net.URLClassLoader(new java.net.URL[0], before)) {
            Thread.currentThread().setContextClassLoader(application);
            api.getRestAPIVersion();
            List<Thread> readers = Thread.getAllStackTraces().keySet().stream()
                    .filter(thread -> thread.getName().equals("operaton-rest-client-reader"))
                    .toList();
            assertThat(readers)
                    .isNotEmpty()
                    .allSatisfy(
                            thread -> assertThat(thread.getContextClassLoader()).isNull());
        } finally {
            Thread.currentThread().setContextClassLoader(before);
        }
    }
}

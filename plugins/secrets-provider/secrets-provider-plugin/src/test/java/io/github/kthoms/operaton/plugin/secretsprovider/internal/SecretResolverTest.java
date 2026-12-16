/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SecretResolverTest {

    /** A provider whose lookup blocks until released, and counts its calls. */
    static final class SlowProvider implements SecretProvider {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public String id() {
            return "slow";
        }

        @Override
        public Lookup lookup(SecretName name) {
            calls.incrementAndGet();
            entered.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("not released");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            return Lookup.found("value-" + calls.get());
        }
    }

    @Test
    void concurrentMissesShareOneLookup() throws Exception {
        SlowProvider provider = new SlowProvider();
        SecretResolver resolver =
                new SecretResolver(List.of(provider), new SecretCache(Duration.ofMinutes(1), System::nanoTime));
        SecretName name = SecretName.parse("crm/api-token");

        CompletableFuture<String> first = CompletableFuture.supplyAsync(() -> resolver.resolve(name));
        assertThat(provider.entered.await(10, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<String> second = CompletableFuture.supplyAsync(() -> resolver.resolve(name));
        provider.release.countDown();

        assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("value-1");
        assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo("value-1");
        assertThat(provider.calls).hasValue(1);
    }

    @Test
    void aLookupInFlightDuringAnInvalidationIsNotCached() throws Exception {
        SlowProvider provider = new SlowProvider();
        SecretCache cache = new SecretCache(Duration.ofMinutes(1), System::nanoTime);
        SecretResolver resolver = new SecretResolver(List.of(provider), cache);
        SecretName name = SecretName.parse("crm/api-token");

        CompletableFuture<String> lookup = CompletableFuture.supplyAsync(() -> resolver.resolve(name));
        assertThat(provider.entered.await(10, TimeUnit.SECONDS)).isTrue();
        cache.invalidate("crm/api-token");
        provider.release.countDown();

        assertThat(lookup.get(10, TimeUnit.SECONDS)).isEqualTo("value-1");
        assertThat(cache.get("crm/api-token")).isNull();
    }
}

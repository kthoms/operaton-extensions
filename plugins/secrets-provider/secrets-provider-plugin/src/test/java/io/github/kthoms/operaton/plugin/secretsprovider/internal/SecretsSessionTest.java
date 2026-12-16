/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretFunctions;
import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** The runtime rule itself: only the marked name, only while it is marked, before any provider call. */
class SecretsSessionTest {

    private final AtomicInteger lookups = new AtomicInteger();
    private final SecretsSession session = new SecretsSession(new SecretResolver(
            List.of(new SecretProvider() {
                @Override
                public String id() {
                    return "counting";
                }

                @Override
                public Lookup lookup(SecretName name) {
                    lookups.incrementAndGet();
                    return Lookup.found("value-of-" + name);
                }
            }),
            new SecretCache(Duration.ZERO, System::nanoTime)));

    @Test
    void aMarkedNameResolves() {
        session.enter(Set.of("a/b"));
        try {
            assertThat(session.resolve("a/b")).isEqualTo("value-of-a/b");
        } finally {
            session.exit();
        }
        assertThat(lookups).hasValue(1);
        assertThat(session.resolvedValuesToNames()).containsEntry("value-of-a/b", "a/b");
    }

    @Test
    void anotherNameWhileMarkedIsRefusedWithoutAnyLookup() {
        session.enter(Set.of("a/b"));
        try {
            assertThatThrownBy(() -> session.resolve("c/d"))
                    .isInstanceOf(SecretsProviderException.class)
                    .hasMessage(SecretFunctions.REFUSAL);
            assertThatThrownBy(() -> session.resolve(null)).hasMessage(SecretFunctions.REFUSAL);
            assertThatThrownBy(() -> session.resolve("../a/b")).hasMessage(SecretFunctions.REFUSAL);
        } finally {
            session.exit();
        }
        assertThat(lookups).hasValue(0);
    }

    @Test
    void theMarkedNameAfterTheMarkIsGoneIsRefused() {
        session.enter(Set.of("a/b"));
        session.exit();

        assertThatThrownBy(() -> session.resolve("a/b")).hasMessage(SecretFunctions.REFUSAL);
        assertThat(lookups).hasValue(0);
    }

    @Test
    void anInnerMarkShadowsTheOuterOne() {
        session.enter(Set.of("a/b"));
        session.enter(Set.of("c/d"));
        try {
            assertThatThrownBy(() -> session.resolve("a/b")).hasMessage(SecretFunctions.REFUSAL);
            assertThat(session.resolve("c/d")).isEqualTo("value-of-c/d");
        } finally {
            session.exit();
            session.exit();
        }
    }
}

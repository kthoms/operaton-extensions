/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The service validates and keeps a snapshot of each connection the caller passes. */
class A2aServiceSnapshotTest {

    private static A2aService service(A2aConnection connection) {
        return new A2aService(
                Map.of("agent", connection),
                List.of(),
                Duration.ofSeconds(5),
                Duration.ofMillis(50),
                Duration.ZERO,
                2000,
                Clock.systemUTC());
    }

    @Test
    void changingTheCallersConnectionAfterConstructionDoesNotChangeWhatTheServiceUses() {
        A2aConnection original = new A2aConnection();
        original.setUrl("https://agent.example.test/a2a");
        original.setBearerToken("secret");
        A2aService service = service(original);

        original.setUrl("http://evil.test/");
        original.setBearerToken("changed");
        original.getHeaders().put("X-Added", "v");

        A2aService.Target target = service.resolve("agent", null);

        assertThat(target.connection()).isNotSameAs(original);
        assertThat(target.connection().getUrl()).isEqualTo("https://agent.example.test/a2a");
        assertThat(target.connection().getBearerToken()).isEqualTo("secret");
        assertThat(target.connection().getHeaders()).isEmpty();
        assertThat(target.cardUri().getHost()).isEqualTo("agent.example.test");
    }

    /** The validated object is the snapshot: a caller's subclass that changes itself while validating is never run. */
    @Test
    void validatesTheSnapshotNotTheCallersObject() {
        A2aConnection flipping = new A2aConnection() {
            @Override
            public void validate(String name) {
                super.validate(name);
                setUrl("http://evil.test/");
            }
        };
        flipping.setUrl("https://agent.example.test/a2a");

        A2aService.Target target = service(flipping).resolve("agent", null);

        assertThat(target.connection().getUrl()).isEqualTo("https://agent.example.test/a2a");
    }
}

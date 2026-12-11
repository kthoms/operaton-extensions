/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The service validates and keeps a snapshot of each connection the caller passes. */
class McpServiceSnapshotTest {

    private static McpService service(McpConnection connection) {
        return new McpService(Map.of("tools", connection), List.of(), Duration.ofSeconds(5), 2000);
    }

    @Test
    void changingTheCallersConnectionAfterConstructionDoesNotChangeWhatTheServiceUses() {
        McpConnection original = new McpConnection();
        original.setUrl("https://tools.example.test/mcp");
        original.setBearerToken("secret");
        McpService service = service(original);

        original.setUrl("http://evil.test/");
        original.setBearerToken("changed");
        original.getHeaders().put("X-Added", "v");

        McpService.Target target = service.resolve("tools", null, null);

        assertThat(target.connection()).isNotSameAs(original);
        assertThat(target.connection().getUrl()).isEqualTo("https://tools.example.test/mcp");
        assertThat(target.connection().getBearerToken()).isEqualTo("secret");
        assertThat(target.connection().getHeaders()).isEmpty();
    }

    /** The validated object is the snapshot: a caller's subclass that changes itself while validating is never run. */
    @Test
    void validatesTheSnapshotNotTheCallersObject() {
        McpConnection flipping = new McpConnection() {
            @Override
            public void validate(String name) {
                super.validate(name);
                setUrl("http://evil.test/");
            }
        };
        flipping.setUrl("https://tools.example.test/mcp");

        McpService.Target target = service(flipping).resolve("tools", null, null);

        assertThat(target.connection().getUrl()).isEqualTo("https://tools.example.test/mcp");
    }
}

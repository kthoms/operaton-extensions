/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.example;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The inbound secret has no published default: with {@code ASSISTANT_TOKEN} or {@code LOOPBACK_TOKEN} unset (one at a time, the other set), that MCP client's
 * token is blank and the application refuses to start, instead of accepting a value that is in the repository. The process environment is removed from the
 * application's environment, so a value exported in the shell that runs the build cannot hide the failure.
 * PostgreSQL is needed because the engine starts before the check runs.
 */
@Testcontainers
class UnsetTokenIT {

    @Container
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    /** Each token on its own: the other one is set, so only the client of the unset token can cause the refusal. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "LOOPBACK_TOKEN|MCP server: client 'assistant'",
                "ASSISTANT_TOKEN|MCP server: client 'finance-loopback'"
            })
    void refusesToStartWithoutClientToken(String set, String expectedClient) {
        Map<String, Object> overrides = Map.of(
                "server.port",
                "0",
                "spring.datasource.url",
                postgres.getJdbcUrl(),
                "spring.datasource.username",
                postgres.getUsername(),
                "spring.datasource.password",
                postgres.getPassword(),
                set,
                "a-valid-token-for-the-other-client");
        SpringApplicationBuilder app = new SpringApplicationBuilder(PurchaseRequestApplication.class)
                .initializers(context -> {
                    MutablePropertySources sources = context.getEnvironment().getPropertySources();
                    sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                    sources.addFirst(new MapPropertySource("UnsetTokenIT", overrides));
                });

        assertThatThrownBy(() -> app.run().close())
                .rootCause()
                .hasMessageContaining(expectedClient)
                .hasMessageContaining("token is required");
    }
}

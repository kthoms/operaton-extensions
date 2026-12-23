/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.example;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The inbound secret has no published default: with {@code TWILIO_AUTH_TOKEN} unset, the Twilio provider has no auth-token and the application refuses to
 * start, instead of accepting a value that is in the repository. The process environment is removed from the
 * application's environment, so a value exported in the shell that runs the build cannot hide the failure.
 * PostgreSQL is needed because the engine starts before the check runs.
 */
@Testcontainers
class UnsetAuthTokenIT {

    @Container
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Test
    void refusesToStartWithoutTwilioAuthToken() {
        Map<String, Object> overrides = Map.of(
                "server.port", "0",
                "spring.datasource.url", postgres.getJdbcUrl(),
                "spring.datasource.username", postgres.getUsername(),
                "spring.datasource.password", postgres.getPassword());
        SpringApplicationBuilder app = new SpringApplicationBuilder(ReminderApplication.class).initializers(context -> {
            MutablePropertySources sources = context.getEnvironment().getPropertySources();
            sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
            sources.addFirst(new MapPropertySource("UnsetAuthTokenIT", overrides));
        });

        assertThatThrownBy(() -> app.run().close())
                .rootCause()
                .hasMessageContaining("auth-token (or api-key and api-secret) is required for twilio");
    }
}

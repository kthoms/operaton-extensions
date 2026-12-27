/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.example;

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
 * The inbound secret has no published default: with {@code GITHUB_WEBHOOK_SECRET} or {@code PAYMENT_WEBHOOK_SECRET} unset (one at a time, the other set), the
 * route of the unset secret has no signature.secret and the application refuses to start, instead of accepting a value that is in the repository. The process environment is removed from the
 * application's environment, so a value exported in the shell that runs the build cannot hide the failure.
 * PostgreSQL is needed because the engine starts before the check runs.
 */
@Testcontainers
class UnsetSecretIT {

    @Container
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    /** Each secret on its own: the other one is set, so only the route of the unset secret can cause the refusal. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "PAYMENT_WEBHOOK_SECRET|Webhook route 'github-push': preset 'github' needs signature.secret",
                "GITHUB_WEBHOOK_SECRET|Webhook route 'payments': preset 'stripe' needs signature.secret"
            })
    void refusesToStartWithoutSigningSecret(String set, String expectedMessage) {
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
                "a-valid-secret-for-the-other-route");
        SpringApplicationBuilder app = new SpringApplicationBuilder(ReleaseGateApplication.class)
                .initializers(context -> {
                    MutablePropertySources sources = context.getEnvironment().getPropertySources();
                    sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                    sources.addFirst(new MapPropertySource("UnsetSecretIT", overrides));
                });

        assertThatThrownBy(() -> app.run().close()).rootCause().hasMessageContaining(expectedMessage);
    }
}

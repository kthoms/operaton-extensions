/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.example;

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
 * The inbound secrets have no published default: with {@code WHATSAPP_APP_SECRET} or {@code WHATSAPP_VERIFY_TOKEN}
 * unset (each on its own, the other set, and both together), the application refuses to start instead of accepting a value that is in the
 * repository (the connector's validation of the one that is set names the one that is missing). The process environment is removed from the application's environment, so a value exported in the shell
 * that runs the build cannot hide the failure. PostgreSQL is needed because the engine starts before the check runs.
 */
@Testcontainers
class UnsetSecretIT {

    @Container
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    /**
     * Each secret on its own (the other one is set, so only the unset one can cause the refusal), then neither (the
     * first parameter names a property nothing reads).
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "WHATSAPP_VERIFY_TOKEN|WhatsApp Business setting 'app-secret' is required when webhook-verify-token is set",
                "WHATSAPP_APP_SECRET|WhatsApp Business setting 'webhook-verify-token' is required when app-secret is set",
                // neither secret set (the first run without .env): the webhook starter refuses on its own
                "UNSET_SECRETS_MARKER|webhook.enabled is true but operaton.extensions.connector.whatsapp-business.app-secret"
                        + " and operaton.extensions.connector.whatsapp-business.webhook-verify-token are not set"
            })
    void refusesToStartWithoutSecret(String set, String expectedMessage) {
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
                "a-valid-value-for-the-other-secret");
        SpringApplicationBuilder app = new SpringApplicationBuilder(AppointmentApplication.class)
                .initializers(context -> {
                    MutablePropertySources sources = context.getEnvironment().getPropertySources();
                    sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                    sources.addFirst(new MapPropertySource("UnsetSecretIT", overrides));
                });

        assertThatThrownBy(() -> app.run().close()).rootCause().hasMessageContaining(expectedMessage);
    }
}

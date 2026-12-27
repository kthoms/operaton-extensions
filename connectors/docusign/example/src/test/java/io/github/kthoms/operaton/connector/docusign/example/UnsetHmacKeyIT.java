/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.example;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.util.Base64;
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
 * The Connect HMAC key has no published default: with {@code DOCUSIGN_CONNECT_HMAC_KEY} unset, connect.hmac-keys is
 * empty and the application refuses to start, instead of accepting events signed with a key that is in the
 * repository. The process environment is removed from the application's environment, so a key exported in the shell
 * that runs the build cannot hide the failure. The private key is given (it has no default either), so that the
 * HMAC key is the only missing setting, and the OAuth host is a closed local port, so that nothing reaches DocuSign.
 * PostgreSQL is needed because the engine starts before the check runs.
 */
@Testcontainers
class UnsetHmacKeyIT {

    @Container
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Test
    void refusesToStartWithoutConnectHmacKey() throws GeneralSecurityException {
        String prefix = "operaton.extensions.connector.docusign.";
        Map<String, Object> overrides = Map.of(
                "server.port",
                "0",
                prefix + "private-key",
                privateKeyPem(),
                // never DocuSign's own hosts from a test: a closed local port instead
                prefix + "auth-host",
                "localhost:1",
                prefix + "allowed-hosts",
                "localhost",
                prefix + "allow-insecure-http",
                "true",
                "spring.datasource.url",
                postgres.getJdbcUrl(),
                "spring.datasource.username",
                postgres.getUsername(),
                "spring.datasource.password",
                postgres.getPassword());
        SpringApplicationBuilder app = new SpringApplicationBuilder(DocusignApplication.class).initializers(context -> {
            MutablePropertySources sources = context.getEnvironment().getPropertySources();
            sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
            sources.addFirst(new MapPropertySource("UnsetHmacKeyIT", overrides));
        });

        assertThatThrownBy(() -> app.run().close())
                .rootCause()
                .hasMessageContaining("connect.hmac-keys is empty: every delivery would be refused with 503.");
    }

    private static String privateKeyPem() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder()
                        .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----";
    }
}

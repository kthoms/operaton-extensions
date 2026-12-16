/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.github.GithubAccountRegistry;
import io.github.kthoms.operaton.connector.github.GithubConnectorPlugin;
import io.github.kthoms.operaton.connector.github.delegate.AbstractGithubDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GithubConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.github.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GithubConnectorAutoConfiguration.class));

    @Test
    void bindsAccountsAndRegistersPluginAndOneDelegatePerOperation() {
        runner.withPropertyValues(
                        P + "default-account=acme",
                        P + "accounts.acme.token=ghp_test-token-not-real",
                        P + "accounts.acme.default-owner=acme",
                        P + "accounts.acme.default-repo=platform",
                        P + "accounts.acme.max-retries=5",
                        P + "accounts.acme.retry-delay=PT2S",
                        P + "accounts.ghe.base-url=https://ghe.example.com/api/v3",
                        P + "accounts.ghe.app-id=12345",
                        P + "accounts.ghe.installation-id=987",
                        P + "accounts.ghe.private-key-file=" + keyFile())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(GithubConnectorPlugin.class);
                    assertThat(context.getBeansOfType(AbstractGithubDelegate.class))
                            .hasSize(10);
                    GithubAccountRegistry registry = context.getBean(GithubAccountRegistry.class);
                    assertThat(registry.account(null).account()).isEqualTo("acme");
                    assertThat(registry.account("acme").defaultRepo()).isEqualTo("platform");
                    // the registry hands out no configuration; the bound properties show what was read
                    var bound = context.getBean(GithubConnectorProperties.class).getAccounts();
                    assertThat(bound.get("acme").getMaxRetries()).isEqualTo(5);
                    assertThat(bound.get("acme").getRetryDelay()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(bound.get("ghe").getBaseUrl()).isEqualTo("https://ghe.example.com/api/v3");
                });
    }

    @Test
    void refusesToStartWithoutAccounts() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No GitHub account configured"));
    }

    @Test
    void refusesToStartWithAnInvalidAccount() {
        runner.withPropertyValues(P + "accounts.acme.default-owner=acme")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("no credential"));
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        String token = P + "accounts.acme.token=ghp_test-token-not-real";
        runner.withPropertyValues(token)
                .run(context -> assertThat(
                                context.getBean(GithubAccountRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(token, P + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(GithubAccountRegistry.class).stringVariableLimit())
                        .isEqualTo(4000));
        for (String value : new String[] {"0", "4001"}) {
            runner.withPropertyValues(token, P + "string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    @Test
    void mapsMaxCallDuration() {
        String token = P + "accounts.acme.token=ghp_test-token-not-real";
        runner.withPropertyValues(token, P + "accounts.acme.max-call-duration=PT45S")
                .run(context -> assertThat(context.getBean(GithubConnectorProperties.class)
                                .getAccounts()
                                .get("acme")
                                .getMaxCallDuration())
                        .isEqualTo(java.time.Duration.ofSeconds(45)));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(GithubConnectorPlugin.class));
    }

    /** A real key file, so that the App account of the first test passes validation at startup. */
    private static String keyFile() {
        try {
            java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            byte[] der = generator.generateKeyPair().getPrivate().getEncoded();
            java.nio.file.Path file = java.nio.file.Files.createTempFile("github-app-test", ".pem");
            file.toFile().deleteOnExit();
            java.nio.file.Files.writeString(
                    file,
                    "-----BEGIN PRIVATE KEY-----\n"
                            + java.util.Base64.getMimeEncoder(64, "\n".getBytes())
                                    .encodeToString(der)
                            + "\n-----END PRIVATE KEY-----\n");
            return file.toString();
        } catch (java.security.GeneralSecurityException | java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}

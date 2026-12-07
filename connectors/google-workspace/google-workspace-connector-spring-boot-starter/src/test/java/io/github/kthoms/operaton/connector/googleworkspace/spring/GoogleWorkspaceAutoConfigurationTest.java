/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.googleworkspace.GoogleAccountConfig;
import io.github.kthoms.operaton.connector.googleworkspace.GoogleWorkspacePlugin;
import io.github.kthoms.operaton.connector.googleworkspace.GoogleWorkspaceRegistry;
import io.github.kthoms.operaton.connector.googleworkspace.delegate.GoogleWorkspaceDelegate;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GoogleWorkspaceAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.connector.google-workspace.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GoogleWorkspaceAutoConfiguration.class));

    private static String keyFile(Path dir) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String pem = "-----BEGIN PRIVATE KEY-----\\n"
                + Base64.getEncoder()
                        .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
                + "\\n-----END PRIVATE KEY-----\\n";
        Path file = dir.resolve("sa.json");
        Files.writeString(
                file,
                "{\"type\":\"service_account\",\"client_email\":\"sa@p.iam.gserviceaccount.com\",\"private_key\":\""
                        + pem + "\",\"token_uri\":\"https://oauth2.googleapis.com/token\"}");
        return file.toString();
    }

    @Test
    void bindsAccountsAndRegistersPluginAndDelegate(@TempDir Path dir) throws Exception {
        String key = keyFile(dir);
        runner.withPropertyValues(
                        PREFIX + "default-account=hr",
                        PREFIX + "accounts.hr.service-account-key-path=" + key,
                        PREFIX + "accounts.hr.subject=admin@example.com",
                        PREFIX
                                + "accounts.hr.scopes=https://www.googleapis.com/auth/spreadsheets,https://www.googleapis.com/auth/gmail.send",
                        PREFIX + "accounts.hr.max-retries=2",
                        PREFIX + "accounts.hr.retry-delay=PT1S",
                        PREFIX + "accounts.hr.max-upload-size=1048576",
                        PREFIX + "accounts.hr.retry-unsafe-operations=true",
                        PREFIX + "accounts.other.service-account-key-path=" + key)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(GoogleWorkspacePlugin.class)
                            .hasSingleBean(GoogleWorkspaceDelegate.class);
                    GoogleWorkspaceRegistry registry = context.getBean(GoogleWorkspaceRegistry.class);
                    assertThat(registry.account(null).name()).isEqualTo("hr");
                    assertThat(registry.names()).containsExactly("hr", "other");
                    GoogleAccountConfig hr = context.getBean(GoogleWorkspaceProperties.class)
                            .getAccounts()
                            .get("hr");
                    assertThat(hr.getRetryDelay()).isEqualTo(Duration.ofSeconds(1));
                    assertThat(hr.getMaxRetries()).isEqualTo(2);
                    assertThat(hr.getMaxUploadSize()).isEqualTo(1048576);
                    assertThat(hr.isRetryUnsafeOperations()).isTrue();
                    assertThat(hr.getScopes()).hasSize(2).contains(GoogleAccountConfig.SCOPE_GMAIL_SEND);
                    assertThat(hr.getSubject()).isEqualTo("admin@example.com");
                });
    }

    @Test
    void refusesToStartWithoutAccounts() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No Google account configured"));
    }

    @Test
    void refusesToStartWithAnInvalidAccount() {
        runner.withPropertyValues(PREFIX + "accounts.a.subject=x@example.com")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("exactly one of service-account-key-path"));
    }

    @Test
    void theStringVariableLimitDefaultsTo2000AndCanBeRaisedTo4000(@TempDir Path dir) throws Exception {
        String key = keyFile(dir);
        runner.withPropertyValues(PREFIX + "accounts.hr.service-account-key-path=" + key)
                .run(context -> assertThat(
                                context.getBean(GoogleWorkspaceRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(
                        PREFIX + "accounts.hr.service-account-key-path=" + key, PREFIX + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(GoogleWorkspaceRegistry.class).stringVariableLimit())
                        .isEqualTo(4000));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void refusesToStartWithAStringVariableLimitOutsideOneTo4000(int limit, @TempDir Path dir) throws Exception {
        String key = keyFile(dir);
        runner.withPropertyValues(
                        PREFIX + "accounts.hr.service-account-key-path=" + key,
                        PREFIX + "string-variable-limit=" + limit)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit));
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(GoogleWorkspaceRegistry.class));
    }
}

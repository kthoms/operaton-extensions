/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.salesforce.SalesforceOrgConfig;
import io.github.kthoms.operaton.connector.salesforce.SalesforcePlugin;
import io.github.kthoms.operaton.connector.salesforce.SalesforceRegistry;
import io.github.kthoms.operaton.connector.salesforce.delegate.SalesforceDelegate;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SalesforceAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.connector.salesforce.";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(SalesforceAutoConfiguration.class));

    private static String keyFile(Path dir) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder()
                        .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        Path file = dir.resolve("server.key");
        Files.writeString(file, pem);
        return file.toString();
    }

    @Test
    void bindsOrgsAndRegistersPluginAndDelegate(@TempDir Path dir) throws Exception {
        String key = keyFile(dir);
        runner.withPropertyValues(
                        PREFIX + "default-org=sales",
                        PREFIX + "orgs.sales.auth-flow=client-credentials",
                        PREFIX + "orgs.sales.login-url=https://acme.my.salesforce.com",
                        PREFIX + "orgs.sales.client-id=3MVG9-consumer-key",
                        PREFIX + "orgs.sales.client-secret=s3cr3t",
                        PREFIX + "orgs.sales.api-version=v61.0",
                        PREFIX + "orgs.sales.token-max-age=PT20M",
                        PREFIX + "orgs.sales.max-retries=2",
                        PREFIX + "orgs.sales.max-call-duration=235s",
                        PREFIX + "orgs.sales.retry-unsafe-operations=true",
                        PREFIX + "orgs.sales.string-variable-limit=4000",
                        PREFIX + "orgs.sales.job-lock-time=PT6M",
                        PREFIX + "orgs.service.auth-flow=jwt-bearer",
                        PREFIX + "orgs.service.login-url=https://test.salesforce.com",
                        PREFIX + "orgs.service.client-id=3MVG9-other",
                        PREFIX + "orgs.service.username=integration@acme.example.sandbox",
                        PREFIX + "orgs.service.private-key-path=" + key)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(SalesforcePlugin.class).hasSingleBean(SalesforceDelegate.class);
                    SalesforceRegistry registry = context.getBean(SalesforceRegistry.class);
                    assertThat(registry.org(null).name()).isEqualTo("sales");
                    assertThat(registry.names()).containsExactly("sales", "service");
                    SalesforceOrgConfig sales = context.getBean(SalesforceProperties.class)
                            .getOrgs()
                            .get("sales");
                    assertThat(sales.getApiVersion()).isEqualTo("61.0");
                    assertThat(sales.getTokenMaxAge()).isEqualTo(Duration.ofMinutes(20));
                    assertThat(sales.getMaxRetries()).isEqualTo(2);
                    assertThat(sales.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(235));
                    assertThat(sales.isRetryUnsafeOperations()).isTrue();
                    assertThat(sales.getStringVariableLimit()).isEqualTo(4000);
                    assertThat(sales.getJobLockTime()).isEqualTo(Duration.ofMinutes(6));
                    assertThat(context.getBean(SalesforceProperties.class)
                                    .getOrgs()
                                    .get("service")
                                    .getStringVariableLimit())
                            .isEqualTo(2000);
                    assertThat(sales.toString()).doesNotContain("s3cr3t");
                });
    }

    @Test
    void refusesToStartWithAStringVariableLimitAbove4000() {
        runner.withPropertyValues(
                        PREFIX + "orgs.a.auth-flow=client-credentials",
                        PREFIX + "orgs.a.login-url=https://acme.my.salesforce.com",
                        PREFIX + "orgs.a.client-id=key",
                        PREFIX + "orgs.a.client-secret=s",
                        PREFIX + "orgs.a.string-variable-limit=4001")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000"));
    }

    @Test
    void refusesToStartWithoutOrgs() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No Salesforce org configured"));
    }

    @Test
    void refusesToStartWithAnIncompleteOrg() {
        runner.withPropertyValues(
                        PREFIX + "orgs.a.auth-flow=client-credentials",
                        PREFIX + "orgs.a.login-url=https://acme.my.salesforce.com",
                        PREFIX + "orgs.a.client-id=key")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("needs 'client-secret'"));
    }

    @Test
    void refusesToStartWhenOneRequestCanOutlastMaxCallDuration() {
        runner.withPropertyValues(
                        PREFIX + "orgs.a.auth-flow=client-credentials",
                        PREFIX + "orgs.a.login-url=https://acme.my.salesforce.com",
                        PREFIX + "orgs.a.client-id=key",
                        PREFIX + "orgs.a.client-secret=secret",
                        PREFIX + "orgs.a.request-timeout=60s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(
                                "one request can take up to PT10M30S, not below max-call-duration PT4M"));
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(SalesforceRegistry.class));
    }
}

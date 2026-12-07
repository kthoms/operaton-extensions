/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.msgraph.GraphAccountRegistry;
import io.github.kthoms.operaton.connector.msgraph.GraphConnectorPlugin;
import io.github.kthoms.operaton.connector.msgraph.delegate.DriveUploadDelegate;
import io.github.kthoms.operaton.connector.msgraph.delegate.TeamsPostMessageDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GraphConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.msgraph.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GraphConnectorAutoConfiguration.class));

    private static final String[] ACCOUNT = {
        P + "accounts.m365.tenant-id=contoso.onmicrosoft.com",
        P + "accounts.m365.client-id=client",
        P + "accounts.m365.client-secret=secret"
    };

    @Test
    void theStringVariableLimitDefaultsTo2000AndCanBeRaisedTo4000() {
        runner.withPropertyValues(ACCOUNT)
                .run(context -> assertThat(
                                context.getBean(GraphAccountRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(ACCOUNT)
                .withPropertyValues(P + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(GraphAccountRegistry.class).stringVariableLimit())
                        .isEqualTo(4000));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void refusesToStartWithAStringVariableLimitOutsideOneTo4000(int limit) {
        runner.withPropertyValues(ACCOUNT)
                .withPropertyValues(P + "string-variable-limit=" + limit)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit));
    }

    @Test
    void bindsAccountsAndRegistersPluginAndDelegates() {
        runner.withPropertyValues(
                        P + "default-account=m365",
                        P + "accounts.m365.tenant-id=contoso.onmicrosoft.com",
                        P + "accounts.m365.client-id=client",
                        P + "accounts.m365.client-secret=secret",
                        P + "accounts.m365.default-user=robot@contoso.com",
                        P + "accounts.m365.max-download-bytes=2048",
                        P + "accounts.m365.retry-delay=PT2S",
                        P + "accounts.m365.max-retries=5",
                        P + "accounts.teams.tenant-id=contoso.onmicrosoft.com",
                        P + "accounts.teams.client-id=client",
                        P + "accounts.teams.refresh-token=r")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(GraphConnectorPlugin.class)
                            .hasSingleBean(DriveUploadDelegate.class)
                            .hasSingleBean(TeamsPostMessageDelegate.class);
                    GraphAccountRegistry registry = context.getBean(GraphAccountRegistry.class);
                    assertThat(registry.account(null).account()).isEqualTo("m365");
                    assertThat(registry.account("m365").config().getMaxDownloadBytes())
                            .isEqualTo(2048);
                    assertThat(registry.account("m365").config().getRetryDelay())
                            .isEqualTo(Duration.ofSeconds(2));
                    assertThat(registry.account("m365").config().getMaxRetries())
                            .isEqualTo(5);
                    assertThat(registry.account("m365").config().getDefaultUser())
                            .isEqualTo("robot@contoso.com");
                    assertThat(registry.account("teams").config().getRefreshToken())
                            .isEqualTo("r");
                });
    }

    @Test
    void aRefreshTokenStoreBeanReplacesTheInMemoryDefault() {
        io.github.kthoms.operaton.connector.msgraph.RefreshTokenStore custom =
                new io.github.kthoms.operaton.connector.msgraph.RefreshTokenStore() {
                    @Override
                    public java.util.Optional<io.github.kthoms.operaton.connector.msgraph.StoredRefreshToken> load(
                            String account) {
                        return java.util.Optional.empty();
                    }

                    @Override
                    public void save(
                            String account, io.github.kthoms.operaton.connector.msgraph.StoredRefreshToken token) {}
                };
        runner.withBean(io.github.kthoms.operaton.connector.msgraph.RefreshTokenStore.class, () -> custom)
                .withPropertyValues(
                        P + "accounts.m365.tenant-id=contoso",
                        P + "accounts.m365.client-id=client",
                        P + "accounts.m365.client-secret=secret")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeansOfType(
                                    io.github.kthoms.operaton.connector.msgraph.RefreshTokenStore.class))
                            .hasSize(1)
                            .containsValue(custom);
                });
    }

    @Test
    void theDefaultStoreIsInMemory() {
        runner.withPropertyValues(
                        P + "accounts.m365.tenant-id=contoso",
                        P + "accounts.m365.client-id=client",
                        P + "accounts.m365.client-secret=secret")
                .run(context -> assertThat(context)
                        .getBean(io.github.kthoms.operaton.connector.msgraph.RefreshTokenStore.class)
                        .isInstanceOf(io.github.kthoms.operaton.connector.msgraph.InMemoryRefreshTokenStore.class));
    }

    @Test
    void refusesToStartWithoutAccounts() {
        runner.run(context -> assertThat(context)
                .hasFailed()
                .getFailure()
                .hasStackTraceContaining("No Microsoft Graph account configured"));
    }

    @Test
    void refusesToStartWithAnInvalidAccount() {
        runner.withPropertyValues(P + "accounts.m365.tenant-id=contoso", P + "accounts.m365.client-id=client")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("no credential"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(GraphConnectorPlugin.class));
    }
}

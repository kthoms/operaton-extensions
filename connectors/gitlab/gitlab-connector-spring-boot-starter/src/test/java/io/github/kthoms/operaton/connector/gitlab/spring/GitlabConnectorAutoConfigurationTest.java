/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.gitlab.GitlabAccountRegistry;
import io.github.kthoms.operaton.connector.gitlab.GitlabConnectorPlugin;
import io.github.kthoms.operaton.connector.gitlab.delegate.AbstractGitlabDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GitlabConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.gitlab.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GitlabConnectorAutoConfiguration.class));

    @Test
    void bindsAccountsAndRegistersPluginAndOneDelegatePerOperation() {
        runner.withPropertyValues(
                        P + "default-account=acme",
                        P + "accounts.acme.token=glpat-test-token-not-real",
                        P + "accounts.acme.default-project=acme/platform",
                        P + "accounts.acme.max-retries=5",
                        P + "accounts.acme.retry-delay=PT2S",
                        P + "accounts.acme.poll-interval=PT10S",
                        P + "accounts.acme.max-pipeline-wait=PT90S",
                        P + "accounts.self.base-url=https://gitlab.example.com/gitlab",
                        P + "accounts.self.token=glpat-other-token-not-real")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(GitlabConnectorPlugin.class);
                    assertThat(context.getBeansOfType(AbstractGitlabDelegate.class))
                            .hasSize(6);
                    GitlabAccountRegistry registry = context.getBean(GitlabAccountRegistry.class);
                    assertThat(registry.account(null).account()).isEqualTo("acme");
                    assertThat(registry.account("acme").defaultProject()).isEqualTo("acme/platform");
                    // the registry hands out no configuration; the bound properties show what was read
                    var bound = context.getBean(GitlabConnectorProperties.class).getAccounts();
                    assertThat(bound.get("acme").getMaxRetries()).isEqualTo(5);
                    assertThat(bound.get("acme").getRetryDelay()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(bound.get("acme").getPollInterval()).isEqualTo(Duration.ofSeconds(10));
                    assertThat(bound.get("acme").getMaxPipelineWait()).isEqualTo(Duration.ofSeconds(90));
                    assertThat(bound.get("self").getBaseUrl()).isEqualTo("https://gitlab.example.com/gitlab");
                });
    }

    @Test
    void refusesToStartWithoutAccounts() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No GitLab account configured"));
    }

    @Test
    void refusesToStartWithAnInvalidAccount() {
        runner.withPropertyValues(P + "accounts.acme.default-project=acme/platform")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("no credential"));
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        String token = P + "accounts.acme.token=glpat-test-token-not-real";
        runner.withPropertyValues(token)
                .run(context -> assertThat(
                                context.getBean(GitlabAccountRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(token, P + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(GitlabAccountRegistry.class).stringVariableLimit())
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
    void plainHttpToAnotherHostNeedsTheOptIn() {
        String token = P + "accounts.acme.token=glpat-test-token-not-real";
        String url = P + "accounts.acme.base-url=http://gitlab.internal:8080";
        runner.withPropertyValues(token, url)
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("allow-insecure-http"));
        GitlabAccountRegistry[] registry = new GitlabAccountRegistry[1];
        runner.withPropertyValues(
                        token,
                        url,
                        P + "accounts.acme.allow-insecure-http=true",
                        P + "accounts.acme.max-call-duration=PT45S")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    registry[0] = context.getBean(GitlabAccountRegistry.class);
                    assertThat(context.getBean(GitlabConnectorProperties.class)
                                    .getAccounts()
                                    .get("acme")
                                    .getMaxCallDuration())
                            .isEqualTo(Duration.ofSeconds(45));
                });
        assertThat(registry[0].stringVariableLimit()).isPositive();
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(GitlabConnectorPlugin.class));
    }
}

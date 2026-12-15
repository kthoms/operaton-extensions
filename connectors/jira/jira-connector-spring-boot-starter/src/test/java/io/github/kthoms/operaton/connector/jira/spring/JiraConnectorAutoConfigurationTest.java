/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.jira.JiraConnectorPlugin;
import io.github.kthoms.operaton.connector.jira.JiraDeployment;
import io.github.kthoms.operaton.connector.jira.JiraInstanceRegistry;
import io.github.kthoms.operaton.connector.jira.delegate.AbstractJiraDelegate;
import io.github.kthoms.operaton.connector.jira.internal.JiraAction;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class JiraConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.jira.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JiraConnectorAutoConfiguration.class));

    @Test
    void bindsInstancesAndRegistersPluginAndOneDelegatePerOperation() {
        runner.withPropertyValues(
                        P + "default-instance=acme",
                        P + "instances.acme.deployment=cloud",
                        P + "instances.acme.base-url=https://acme.atlassian.net",
                        P + "instances.acme.email=bot@acme.example",
                        P + "instances.acme.api-token=cloud-token",
                        P + "instances.acme.max-retries=5",
                        P + "instances.acme.request-timeout=PT7S",
                        P + "instances.onprem.deployment=data-center",
                        P + "instances.onprem.base-url=https://jira.acme.example/jira",
                        P + "instances.onprem.personal-access-token=pat")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(JiraConnectorPlugin.class);
                    assertThat(context.getBeansOfType(AbstractJiraDelegate.class))
                            .hasSize(JiraAction.values().length);
                    JiraInstanceRegistry registry = context.getBean(JiraInstanceRegistry.class);
                    assertThat(registry.instance(null).name()).isEqualTo("acme");
                    assertThat(registry.instance("onprem").deployment()).isEqualTo(JiraDeployment.DATA_CENTER);
                    assertThat(context.getBean(JiraConnectorProperties.class)
                                    .getInstances()
                                    .get("acme")
                                    .getRequestTimeout())
                            .isEqualTo(Duration.ofSeconds(7));
                });
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        String[] instance = {
            P + "instances.acme.deployment=cloud",
            P + "instances.acme.base-url=https://acme.atlassian.net",
            P + "instances.acme.email=bot@acme.example",
            P + "instances.acme.api-token=cloud-token"
        };
        runner.withPropertyValues(instance)
                .run(context -> assertThat(
                                context.getBean(JiraInstanceRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(instance)
                .withPropertyValues(P + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(JiraInstanceRegistry.class).stringVariableLimit())
                        .isEqualTo(4000));
        for (String value : new String[] {"0", "4001"}) {
            runner.withPropertyValues(instance)
                    .withPropertyValues(P + "string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    @Test
    void refusesToStartWithoutInstances() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No Jira instance configured"));
    }

    @Test
    void refusesToStartWithInvalidInstance() {
        runner.withPropertyValues(
                        P + "instances.a.deployment=cloud",
                        P + "instances.a.base-url=https://acme.atlassian.net",
                        P + "instances.a.email=bot@acme.example")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("api-token is required for deployment cloud"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(JiraConnectorPlugin.class));
    }
}

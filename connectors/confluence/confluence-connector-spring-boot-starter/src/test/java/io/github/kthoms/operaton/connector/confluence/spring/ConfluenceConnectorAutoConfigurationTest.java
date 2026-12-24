/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.confluence.ConfluenceConnectorPlugin;
import io.github.kthoms.operaton.connector.confluence.ConfluenceDeployment;
import io.github.kthoms.operaton.connector.confluence.ConfluenceInstanceRegistry;
import io.github.kthoms.operaton.connector.confluence.delegate.AbstractConfluenceDelegate;
import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ConfluenceConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.confluence.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ConfluenceConnectorAutoConfiguration.class));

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
                        P + "instances.onprem.base-url=https://confluence.acme.example/confluence",
                        P + "instances.onprem.personal-access-token=pat")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ConfluenceConnectorPlugin.class);
                    assertThat(context.getBeansOfType(AbstractConfluenceDelegate.class))
                            .hasSize(ConfluenceAction.values().length);
                    ConfluenceInstanceRegistry registry = context.getBean(ConfluenceInstanceRegistry.class);
                    assertThat(registry.instance(null).name()).isEqualTo("acme");
                    assertThat(registry.instance("onprem").deployment()).isEqualTo(ConfluenceDeployment.DATA_CENTER);
                    assertThat(context.getBean(ConfluenceConnectorProperties.class)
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
                .run(context -> assertThat(context.getBean(ConfluenceInstanceRegistry.class)
                                .stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(instance)
                .withPropertyValues(P + "string-variable-limit=4000")
                .run(context -> assertThat(context.getBean(ConfluenceInstanceRegistry.class)
                                .stringVariableLimit())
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
        runner.run(context -> assertThat(context)
                .hasFailed()
                .getFailure()
                .hasStackTraceContaining("No Confluence instance configured"));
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
                .run(context -> assertThat(context).doesNotHaveBean(ConfluenceConnectorPlugin.class));
    }
}

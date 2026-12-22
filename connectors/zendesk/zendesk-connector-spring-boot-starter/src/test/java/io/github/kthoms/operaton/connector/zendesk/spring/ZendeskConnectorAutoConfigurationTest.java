/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.zendesk.ZendeskConnectorPlugin;
import io.github.kthoms.operaton.connector.zendesk.ZendeskInstanceRegistry;
import io.github.kthoms.operaton.connector.zendesk.delegate.AbstractZendeskDelegate;
import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ZendeskConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.zendesk.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ZendeskConnectorAutoConfiguration.class));

    @Test
    void bindsInstancesAndRegistersPluginAndOneDelegatePerOperation() {
        runner.withPropertyValues(
                        P + "default-instance=acme",
                        P + "instances.acme.subdomain=acme",
                        P + "instances.acme.email=bot@acme.example",
                        P + "instances.acme.api-token=api-token",
                        P + "instances.acme.max-retries=5",
                        P + "instances.acme.request-timeout=PT7S",
                        P + "instances.partner.base-url=http://zendesk.internal.example",
                        P + "instances.partner.allow-insecure-http=true",
                        P + "instances.partner.oauth-access-token=oauth")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ZendeskConnectorPlugin.class);
                    assertThat(context.getBeansOfType(AbstractZendeskDelegate.class))
                            .hasSize(ZendeskAction.values().length);
                    ZendeskInstanceRegistry registry = context.getBean(ZendeskInstanceRegistry.class);
                    assertThat(registry.instance(null).name()).isEqualTo("acme");
                    assertThat(registry.instance("partner").ticketUrl("7"))
                            .isEqualTo("http://zendesk.internal.example/agent/tickets/7");
                    assertThat(registry.instance("acme").ticketUrl("7"))
                            .isEqualTo("https://acme.zendesk.com/agent/tickets/7");
                    assertThat(context.getBean(ZendeskConnectorProperties.class)
                                    .getInstances()
                                    .get("acme")
                                    .getRequestTimeout())
                            .isEqualTo(Duration.ofSeconds(7));
                });
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        String[] instance = {
            P + "instances.acme.subdomain=acme",
            P + "instances.acme.email=bot@acme.example",
            P + "instances.acme.api-token=api-token"
        };
        runner.withPropertyValues(instance)
                .run(context -> assertThat(
                                context.getBean(ZendeskInstanceRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(instance)
                .withPropertyValues(P + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(ZendeskInstanceRegistry.class).stringVariableLimit())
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
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No Zendesk instance configured"));
    }

    @Test
    void refusesToStartWithInvalidInstance() {
        runner.withPropertyValues(P + "instances.a.subdomain=acme", P + "instances.a.email=bot@acme.example")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(
                                "credentials are required: email and api-token, or oauth-access-token"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(ZendeskConnectorPlugin.class));
    }
}

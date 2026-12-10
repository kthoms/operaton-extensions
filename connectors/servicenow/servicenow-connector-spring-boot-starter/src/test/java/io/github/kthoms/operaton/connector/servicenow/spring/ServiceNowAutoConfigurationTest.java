/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.servicenow.ServiceNowInstanceConfig;
import io.github.kthoms.operaton.connector.servicenow.ServiceNowPlugin;
import io.github.kthoms.operaton.connector.servicenow.ServiceNowRegistry;
import io.github.kthoms.operaton.connector.servicenow.delegate.ServiceNowDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ServiceNowAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.connector.servicenow.";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ServiceNowAutoConfiguration.class));

    @Test
    void bindsInstancesAndRegistersPluginAndDelegate() {
        runner.withPropertyValues(
                        PREFIX + "default-instance=itsm",
                        PREFIX + "instances.itsm.auth=oauth-client-credentials",
                        PREFIX + "instances.itsm.instance-url=https://acme.service-now.com",
                        PREFIX + "instances.itsm.client-id=client-id",
                        PREFIX + "instances.itsm.client-secret=s3cr3t",
                        PREFIX + "instances.itsm.allowed-tables=incident,sc_request,change_request",
                        PREFIX + "instances.itsm.token-max-age=PT20M",
                        PREFIX + "instances.itsm.max-retries=1",
                        PREFIX + "instances.itsm.max-call-duration=235s",
                        PREFIX + "instances.itsm.retry-unsafe-operations=true",
                        PREFIX + "instances.itsm.string-variable-limit=4000",
                        PREFIX + "instances.itsm.page-size=250",
                        PREFIX + "instances.itsm.job-lock-time=PT6M",
                        PREFIX + "instances.legacy.auth=basic",
                        PREFIX + "instances.legacy.instance-url=https://legacy.service-now.com",
                        PREFIX + "instances.legacy.username=integration",
                        PREFIX + "instances.legacy.password=pw")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ServiceNowPlugin.class).hasSingleBean(ServiceNowDelegate.class);
                    ServiceNowRegistry registry = context.getBean(ServiceNowRegistry.class);
                    assertThat(registry.instance(null).name()).isEqualTo("itsm");
                    assertThat(registry.names()).containsExactly("itsm", "legacy");
                    ServiceNowInstanceConfig itsm = context.getBean(ServiceNowProperties.class)
                            .getInstances()
                            .get("itsm");
                    assertThat(itsm.getAllowedTables()).containsExactly("incident", "sc_request", "change_request");
                    assertThat(itsm.getTokenMaxAge()).isEqualTo(Duration.ofMinutes(20));
                    assertThat(itsm.getMaxRetries()).isEqualTo(1);
                    assertThat(itsm.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(235));
                    assertThat(itsm.isRetryUnsafeOperations()).isTrue();
                    assertThat(itsm.getStringVariableLimit()).isEqualTo(4000);
                    assertThat(itsm.getPageSize()).isEqualTo(250);
                    assertThat(itsm.getJobLockTime()).isEqualTo(Duration.ofMinutes(6));
                    assertThat(context.getBean(ServiceNowProperties.class)
                                    .getInstances()
                                    .get("legacy")
                                    .getStringVariableLimit())
                            .isEqualTo(2000);
                    assertThat(itsm.toString()).doesNotContain("s3cr3t");
                });
    }

    @Test
    void refusesToStartWithAStringVariableLimitAbove4000() {
        runner.withPropertyValues(
                        PREFIX + "instances.a.auth=basic",
                        PREFIX + "instances.a.instance-url=https://acme.service-now.com",
                        PREFIX + "instances.a.username=u",
                        PREFIX + "instances.a.password=p",
                        PREFIX + "instances.a.string-variable-limit=4001")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000"));
    }

    @Test
    void refusesToStartWithoutInstances() {
        runner.run(context -> assertThat(context)
                .hasFailed()
                .getFailure()
                .hasStackTraceContaining("No ServiceNow instance configured"));
    }

    @Test
    void refusesToStartWithAnIncompleteInstance() {
        runner.withPropertyValues(
                        PREFIX + "instances.a.auth=oauth-password",
                        PREFIX + "instances.a.instance-url=https://acme.service-now.com",
                        PREFIX + "instances.a.client-id=id",
                        PREFIX + "instances.a.client-secret=s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("username is required for auth oauth-password"));
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(ServiceNowRegistry.class));
    }
}

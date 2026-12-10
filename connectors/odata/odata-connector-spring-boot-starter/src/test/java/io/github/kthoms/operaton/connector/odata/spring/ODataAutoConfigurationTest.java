/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.odata.ODataPlugin;
import io.github.kthoms.operaton.connector.odata.ODataRegistry;
import io.github.kthoms.operaton.connector.odata.ODataServiceConfig;
import io.github.kthoms.operaton.connector.odata.delegate.ODataDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ODataAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.connector.odata.";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ODataAutoConfiguration.class));

    @Test
    void bindsServicesAndRegistersPluginAndDelegate() {
        runner.withPropertyValues(
                        PREFIX + "default-service=erp",
                        PREFIX + "services.erp.service-root=https://erp.example/odata/v4/sales/",
                        PREFIX + "services.erp.authentication=basic",
                        PREFIX + "services.erp.username=integration",
                        PREFIX + "services.erp.password=s3cr3t",
                        PREFIX + "services.erp.csrf-protection=true",
                        PREFIX + "services.erp.headers.sap-client=100",
                        PREFIX + "services.erp.max-page-size=200",
                        PREFIX + "services.erp.max-results=5000",
                        PREFIX + "services.erp.max-retries=2",
                        PREFIX + "services.erp.operation-timeout=PT2M",
                        PREFIX + "services.erp.string-variable-limit=4000",
                        PREFIX + "services.crm.service-root=https://crm.example/api/data/v9.2",
                        PREFIX + "services.crm.authentication=oauth2-client-credentials",
                        PREFIX + "services.crm.token-url=https://login.example/token",
                        PREFIX + "services.crm.client-id=id",
                        PREFIX + "services.crm.client-secret=secret",
                        PREFIX + "services.crm.scope=https://crm.example/.default")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ODataPlugin.class).hasSingleBean(ODataDelegate.class);
                    ODataRegistry registry = context.getBean(ODataRegistry.class);
                    assertThat(registry.service(null).name()).isEqualTo("erp");
                    assertThat(registry.names()).containsExactly("erp", "crm");
                    ODataServiceConfig erp =
                            context.getBean(ODataProperties.class).getServices().get("erp");
                    assertThat(erp.getServiceRoot()).isEqualTo("https://erp.example/odata/v4/sales");
                    assertThat(erp.isCsrfProtection()).isTrue();
                    assertThat(erp.getHeaders()).containsEntry("sap-client", "100");
                    assertThat(erp.getMaxPageSize()).isEqualTo(200);
                    assertThat(erp.getMaxResults()).isEqualTo(5000);
                    assertThat(erp.getMaxRetries()).isEqualTo(2);
                    assertThat(erp.getOperationTimeout()).isEqualTo(Duration.ofMinutes(2));
                    assertThat(erp.getStringVariableLimit()).isEqualTo(4000);
                    assertThat(erp.toString()).doesNotContain("s3cr3t");
                    assertThat(registry.service("crm").stringVariableLimit()).isEqualTo(2000);
                });
    }

    @Test
    void refusesToStartWithAStringVariableLimitAbove4000() {
        runner.withPropertyValues(
                        PREFIX + "services.a.service-root=https://erp.example/odata",
                        PREFIX + "services.a.authentication=none",
                        PREFIX + "services.a.string-variable-limit=4001")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000"));
    }

    @Test
    void refusesToStartWithoutServices() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No OData service configured"));
    }

    @Test
    void refusesToStartWithAnIncompleteService() {
        runner.withPropertyValues(
                        PREFIX + "services.a.service-root=https://erp.example/odata",
                        PREFIX + "services.a.authentication=basic",
                        PREFIX + "services.a.username=u")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("password is required"));
    }

    @Test
    void refusesToStartWithAnUnencryptedServiceRoot() {
        runner.withPropertyValues(
                        PREFIX + "services.a.service-root=http://erp.example/odata",
                        PREFIX + "services.a.authentication=none")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("not a valid absolute https URL"));
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(ODataRegistry.class));
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.einvoice.EInvoiceConnectorPlugin;
import io.github.kthoms.operaton.connector.einvoice.connector.EInvoiceDelegate;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceOperationException;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceService;
import io.github.kthoms.operaton.connector.einvoice.invoice.Profile;
import io.github.kthoms.operaton.connector.einvoice.invoice.Settings;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/** Property binding, the switch, the conditional beans and the plugin in a real engine (TEST-11). */
class EInvoiceConnectorAutoConfigurationTest {

    private static final String PREFIX = EInvoiceConnectorProperties.PREFIX + ".";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EInvoiceConnectorAutoConfiguration.class));

    @Test
    void registersThePluginByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(EInvoiceConnectorPlugin.class).hasBean("einvoicePlugin");
            assertThat(context.getBean(EInvoiceConnectorProperties.class).isEnabled())
                    .isTrue();
        });
    }

    @Test
    void defaultsAreAppliedWithoutAnyProperty() {
        runner.run(context -> {
            assertThat(context.getBean("einvoice")).isInstanceOf(EInvoiceDelegate.class);
            assertThat(context.getBean(EInvoiceService.class).settings()).isEqualTo(Settings.defaults());
        });
    }

    @Test
    void everyPropertyIsBoundOntoTheServiceSettings() {
        runner.withPropertyValues(
                        PREFIX + "max-document-size=2MB",
                        PREFIX + "max-xml-depth=12",
                        PREFIX + "max-xml-elements=345",
                        PREFIX + "max-lines=67",
                        PREFIX + "parse-timeout=7s",
                        PREFIX + "max-concurrent-parses=3")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(EInvoiceService.class).settings())
                            .isEqualTo(new Settings(2L * 1024 * 1024, 12, 345, 67, 7000, 3));
                    EInvoiceConnectorProperties properties = context.getBean(EInvoiceConnectorProperties.class);
                    assertThat(properties.getMaxDocumentSize()).isEqualTo(DataSize.ofMegabytes(2));
                    assertThat(properties.getMaxXmlDepth()).isEqualTo(12);
                    assertThat(properties.getMaxXmlElements()).isEqualTo(345);
                    assertThat(properties.getMaxLines()).isEqualTo(67);
                    assertThat(properties.getParseTimeout()).isEqualTo(java.time.Duration.ofSeconds(7));
                    assertThat(properties.getMaxConcurrentParses()).isEqualTo(3);
                });
    }

    @Test
    void anInvalidLimitStopsTheStartupNamingTheLimit() {
        runner.withPropertyValues(PREFIX + "max-lines=0")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("maxLines"));
        runner.withPropertyValues(PREFIX + "max-xml-depth=2")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("maxXmlDepth"));
    }

    @Test
    void aParseTimeoutOrCapBelowOneStopsTheStartupAndNamesTheLimit() {
        String[][] invalid = {
            {"parse-timeout=0s", "parse-timeout must be at least 1 ms"},
            {"parse-timeout=-1s", "parse-timeout must be at least 1 ms"},
            {"max-concurrent-parses=0", "max-concurrent-parses must be between 1 and 1000"},
            {"max-concurrent-parses=-1", "max-concurrent-parses must be between 1 and 1000"},
            {"max-concurrent-parses=1001", "max-concurrent-parses must be between 1 and 1000, got 1001"},
            {"max-concurrent-parses=2147483647", "max-concurrent-parses must be between 1 and 1000, got 2147483647"}
        };
        for (String[] property : invalid) {
            runner.withPropertyValues(PREFIX + property[0])
                    .run(context -> assertThat(context)
                            .as(property[0])
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining(property[1]));
        }
    }

    @Test
    void aParseTimeoutBelowOneMillisecondOrMissingFailsNamingTheProperty() {
        EInvoiceConnectorProperties properties = new EInvoiceConnectorProperties();
        properties.setParseTimeout(java.time.Duration.ofNanos(500_000));
        org.assertj.core.api.Assertions.assertThatThrownBy(properties::toPlugin)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("parse-timeout must be at least 1 ms");
        properties.setParseTimeout(java.time.Duration.ofSeconds(Long.MIN_VALUE / 2));
        org.assertj.core.api.Assertions.assertThatThrownBy(properties::toPlugin)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("parse-timeout must be at least 1 ms, got ");
        properties.setParseTimeout(null);
        org.assertj.core.api.Assertions.assertThatThrownBy(properties::toPlugin)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("parse-timeout must be set");
    }

    @Test
    void aHugeParseTimeoutSaturatesInsteadOfOverflowing() {
        EInvoiceConnectorProperties properties = new EInvoiceConnectorProperties();
        properties.setParseTimeout(java.time.Duration.ofSeconds(Long.MAX_VALUE));
        EInvoiceConnectorPlugin plugin = properties.toPlugin();
        assertThat(plugin.getService().settings().parseTimeoutMillis()).isEqualTo(Long.MAX_VALUE);
        plugin.close();
    }

    @Test
    void closingTheContextClosesThePluginAndItsServiceAndASecondCloseIsHarmless() {
        runner.run(context -> {
            EInvoiceConnectorPlugin plugin = context.getBean(EInvoiceConnectorPlugin.class);
            EInvoiceService service = plugin.getService();
            byte[] xml = {'<', 'a', '/', '>'};
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.parse(xml))
                    .hasMessageNotContaining("service is closed");
            context.close();
            // the first close closed the service
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.parse(xml))
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessage("The E-Invoice service is closed");
            plugin.close();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.parse(xml))
                    .hasMessage("The E-Invoice service is closed");
        });
    }

    @Test
    void theServiceBeanHasNoDestroyMethodBecauseThePluginOwnsAndClosesIt() {
        runner.run(context -> {
            assertThat(context.getBeanFactory()
                            .getBeanDefinition("einvoiceService")
                            .getDestroyMethodName())
                    .isEmpty();
            // the plugin bean keeps the inferred close(), which closes the service when the context closes
            EInvoiceService service = context.getBean(EInvoiceService.class);
            assertThat(service)
                    .isSameAs(context.getBean(EInvoiceConnectorPlugin.class).getService());
        });
    }

    @Test
    void theConfiguredServiceCreatesAndReadsAnInvoiceWithThePdfAndXmlLibrariesOfTheSpringBootClasspath() {
        runner.run(context -> {
            EInvoiceService service = context.getBean(EInvoiceService.class);
            byte[] xml = service.createXml(invoice(), Profile.XRECHNUNG, true).xml();
            assertThat(service.parse(xml).invoice().number()).isEqualTo("SB-1");
            byte[] pdf = service.createPdf(invoice(), null, Profile.EN16931, "EN", true)
                    .pdf();
            assertThat(service.parse(pdf).format()).isEqualTo("PDF");
        });
    }

    private static Map<String, Object> invoice() {
        Map<String, Object> seller = new LinkedHashMap<>();
        seller.put("name", "Muster Software GmbH");
        seller.put("street", "Beispielweg 1");
        seller.put("postalCode", "50667");
        seller.put("city", "Köln");
        seller.put("country", "DE");
        seller.put("vatId", "DE123456789");
        seller.put("endpointId", "billing@muster-software.example");
        seller.put("contactName", "Erika Beispiel");
        seller.put("contactPhone", "+49 221 555 0100");
        seller.put("contactEmail", "billing@muster-software.example");
        Map<String, Object> buyer = new LinkedHashMap<>();
        buyer.put("name", "Stadtverwaltung Beispielstadt");
        buyer.put("street", "Rathausplatz 2");
        buyer.put("postalCode", "10115");
        buyer.put("city", "Berlin");
        buyer.put("country", "DE");
        buyer.put("endpointId", "rechnung@beispielstadt.example");
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("name", "Consulting day");
        line.put("quantity", new BigDecimal("2"));
        line.put("unitPrice", "500.00");
        line.put("vatRate", new BigDecimal("19"));
        Map<String, Object> payment = new LinkedHashMap<>();
        payment.put("iban", "DE02120300000000202051");
        Map<String, Object> invoice = new LinkedHashMap<>();
        invoice.put("number", "SB-1");
        invoice.put("issueDate", "2026-03-15");
        invoice.put("dueDate", "2026-04-14");
        invoice.put("currency", "EUR");
        invoice.put("buyerReference", "04011000-12345-34");
        invoice.put("seller", seller);
        invoice.put("buyer", buyer);
        invoice.put("payment", payment);
        invoice.put("lines", List.of(line));
        return invoice;
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(EInvoiceConnectorPlugin.class);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(EInvoiceConnectorPlugin.class);
            assertThat(context.getBean(EInvoiceConnectorProperties.class).isEnabled())
                    .isTrue();
        });
    }

    @Test
    void aValueThatIsNoBooleanFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "enabled=maybe").run(context -> {
            assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "enabled");
        });
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        runner.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(EInvoiceConnectorPlugin.class);
            assertThat(context.getBean(EInvoiceConnectorPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.run(context -> {
            EInvoiceConnectorPlugin plugin = context.getBean(EInvoiceConnectorPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("einvoice-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(plugin);
            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                assertThat(((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                                .getProcessEnginePlugins())
                        .containsExactly(plugin);
                BpmnModelInstance model = Bpmn.createExecutableProcess("pluginSmoke")
                        .startEvent()
                        .endEvent()
                        .done();
                engine.getRepositoryService()
                        .createDeployment()
                        .addModelInstance("pluginSmoke.bpmn", model)
                        .deploy();
                String instanceId = engine.getRuntimeService()
                        .startProcessInstanceByKey("pluginSmoke")
                        .getId();
                assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceId(instanceId)
                                .count())
                        .isZero();
                assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instanceId)
                                .finished()
                                .count())
                        .isEqualTo(1);
            } finally {
                engine.close();
            }
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final EInvoiceConnectorPlugin PLUGIN = new EInvoiceConnectorPlugin();

        @Bean
        EInvoiceConnectorPlugin einvoicePlugin() {
            return PLUGIN;
        }
    }
}

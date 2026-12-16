/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * What {@code bpm-platform.xml} can configure: the engine applies a plugin's properties with
 * {@link PropertyHelper#applyProperties}, which converts only int, long, float and boolean and passes everything else
 * as a String to a single, non-overloaded setter.
 */
@Deployment(resources = "processes/crm-sync.bpmn")
class BpmPlatformPropertiesTest {

    private static final Set<Class<?>> CONVERTIBLE =
            Set.of(String.class, int.class, long.class, float.class, boolean.class);

    final CrmClient crm = new CrmClient();

    @RegisterExtension
    final ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurator(cfg -> {
                cfg.setBeans(Map.of("crmClient", crm));
                SecretsProviderPlugin plugin = new SecretsProviderPlugin();
                // exactly what the engine does with the properties of a <plugin> element of bpm-platform.xml
                Map<String, String> properties = new LinkedHashMap<>();
                properties.put("providersText", "environment");
                properties.put("cacheTtlSeconds", "60");
                properties.put("environmentPrefix", "OPERATON_SECRET_");
                PropertyHelper.applyProperties(plugin, properties);
                cfg.getProcessEnginePlugins().add(plugin);
            })
            .closeEngineAfterEachTest()
            .build();

    @Test
    void theTextPropertiesConfigureAWorkingPlugin() {
        engine.getRuntimeService().startProcessInstanceByKey("crm-sync", Map.of("customerId", "C-1"));
        assertThat(crm.sendCalls).containsExactly(SecretFunctionEngineTest.TOKEN + "|C-1");
    }

    /** The engine's own parser reads the file; the plugin is configured with what comes out, as the container does. */
    @Test
    void aRealBpmPlatformXmlConfiguresEverySetting() {
        String xml = """
                <bpm-platform xmlns="http://www.operaton.org/schema/1.0/BpmPlatform">
                  <job-executor><job-acquisition name="default"/></job-executor>
                  <process-engine name="default">
                    <job-acquisition>default</job-acquisition>
                    <plugins><plugin>
                      <class>io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderPlugin</class>
                      <properties>
                        <property name="providersText">environment, vault</property>
                        <property name="cacheTtlSeconds">120</property>
                        <property name="environmentPrefix">APP_SECRET_</property>
                        <property name="vaultAddress">https://vault.example.org:8200</property>
                        <property name="vaultKvMount">kv</property>
                        <property name="vaultAuthMethod">kubernetes</property>
                        <property name="vaultKubernetesRole">operaton</property>
                        <property name="vaultKubernetesAuthMount">k8s-prod</property>
                        <property name="vaultKubernetesJwtPath">/var/run/secrets/tokens/vault</property>
                        <property name="vaultRequestTimeoutMillis">2500</property>
                        <property name="vaultAllowInsecureHttp">false</property>
                      </properties>
                    </plugin></plugins>
                  </process-engine>
                </bpm-platform>
                """;
        Map<String, String> properties = BpmPlatformXmlSupport.pluginProperties(xml);
        SecretsProviderPlugin plugin = new SecretsProviderPlugin();

        PropertyHelper.applyProperties(plugin, properties);

        assertThat(plugin.validate()).containsExactly("environment", "vault");
    }

    @Test
    void theTokenSettingTakesAnEnvironmentReferenceSoTheXmlHoldsNoSecret() {
        SecretsProviderPlugin plugin = new SecretsProviderPlugin();
        PropertyHelper.applyProperties(
                plugin,
                Map.of(
                        "providersText", "vault",
                        "vaultAddress", "https://vault.example.org:8200",
                        "vaultToken", "env:TEST_VAULT_TOKEN"));
        assertThat(plugin.validate()).containsExactly("vault");
    }

    /** Class guard: a setting of a type the engine cannot convert needs a text setter. */
    @Test
    void everySettingOfAnUnconvertibleTypeHasATextSetter() {
        List<String> missing = new ArrayList<>();
        for (Method setter : SecretsProviderPlugin.class.getMethods()) {
            if (!setter.getName().startsWith("set")
                    || setter.getParameterCount() != 1
                    || CONVERTIBLE.contains(setter.getParameterTypes()[0])) {
                continue;
            }
            boolean hasText = false;
            for (Method other : SecretsProviderPlugin.class.getMethods()) {
                if (other.getName().startsWith(setter.getName())
                        && other.getName().length() > setter.getName().length()
                        && other.getParameterCount() == 1
                        && CONVERTIBLE.contains(other.getParameterTypes()[0])) {
                    hasText = true;
                }
            }
            if (!hasText) {
                missing.add(setter.getName());
            }
        }
        assertThat(missing).as("settings bpm-platform.xml cannot reach").isEmpty();
    }

    @Test
    void settersHaveDistinctNamesSoTheEngineFindsASingleSetter() {
        Map<String, Integer> byName = new LinkedHashMap<>();
        for (Method m : SecretsProviderPlugin.class.getMethods()) {
            if (m.getName().startsWith("set") && m.getParameterCount() == 1) {
                byName.merge(m.getName(), 1, Integer::sum);
            }
        }
        assertThat(byName)
                .allSatisfy((name, count) -> assertThat(count).as(name).isEqualTo(1));
    }
}

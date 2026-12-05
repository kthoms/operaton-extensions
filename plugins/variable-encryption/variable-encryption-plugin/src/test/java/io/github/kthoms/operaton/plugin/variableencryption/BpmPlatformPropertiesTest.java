/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.variableencryption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * What {@code bpm-platform.xml} can configure: the engine applies a plugin's properties with
 * {@link PropertyHelper#applyProperties}, which converts only int, long, float and boolean and passes everything else
 * as a String to a single, non-overloaded setter.
 */
@Deployment(resources = "processes/applicant.bpmn20.xml")
class BpmPlatformPropertiesTest {

    private static final Set<Class<?>> CONVERTIBLE =
            Set.of(String.class, int.class, long.class, float.class, boolean.class);

    /** Settings that are objects and can only be set from code; the README says so. */
    private static final Set<String> CODE_ONLY = Set.of("setKeyProvider");

    @RegisterExtension
    final ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurator(cfg -> {
                VariableEncryptionPlugin plugin = new VariableEncryptionPlugin();
                // exactly what the engine does with the properties of a <plugin> element of bpm-platform.xml
                Map<String, String> properties = new LinkedHashMap<>();
                properties.put("keysLines", "k1=" + TestKeys.KEY_1 + "\n# retired\nk0=" + TestKeys.KEY_2);
                properties.put("activeKeyId", "k1");
                properties.put(
                        "variableNamesLines", "iban\n\n# a regular expression with a comma\nregex:acct-[0-9]{2,4}");
                properties.put("allowPlaintextRead", "false");
                PropertyHelper.applyProperties(plugin, properties);
                cfg.getProcessEnginePlugins().add(plugin);
            })
            .closeEngineAfterEachTest()
            .build();

    @Test
    void keysAndVariableNamesFromTextEncryptTheDesignatedVariablesOnly() {
        RawRows raw = new RawRows(
                ((ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration())
                        .getDataSource());
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "applicant-process",
                        Map.of("iban", "DE89370400440532013000", "acct-123", "ACCOUNT-SECRET", "note", "visible note"));

        assertThat(String.valueOf(raw.runtimeVariable("iban").get("TEXT_"))).doesNotContain("DE8937");
        assertThat(String.valueOf(raw.runtimeVariable("acct-123").get("TEXT_"))).doesNotContain("ACCOUNT-SECRET");
        assertThat(raw.runtimeVariable("note").get("TEXT_")).isEqualTo("visible note");
        // and they read back as they were put in
        assertThat(engine.getRuntimeService()
                        .createVariableInstanceQuery()
                        .variableName("iban")
                        .singleResult()
                        .getValue())
                .isEqualTo("DE89370400440532013000");
    }

    /** The engine's own parser reads the file; the plugin is configured with what comes out, as the container does. */
    @Test
    void aRealBpmPlatformXmlConfiguresThePlugin() {
        String xml = """
                <bpm-platform xmlns="http://www.operaton.org/schema/1.0/BpmPlatform">
                  <job-executor><job-acquisition name="default"/></job-executor>
                  <process-engine name="default">
                    <job-acquisition>default</job-acquisition>
                    <plugins><plugin>
                      <class>io.github.kthoms.operaton.plugin.variableencryption.VariableEncryptionPlugin</class>
                      <properties>
                        <property name="keysLines">
                          k0=%s
                        </property>
                        <property name="activeKeyId">k0</property>
                        <property name="variableNamesLines">
                          iban
                          regex:acct-[0-9]{2,4}
                        </property>
                      </properties>
                    </plugin></plugins>
                  </process-engine>
                </bpm-platform>
                """.formatted(TestKeys.KEY_2);
        Map<String, String> properties = BpmPlatformXmlSupport.pluginProperties(xml);
        assertThat(properties.get("activeKeyId")).isEqualTo("k0");
        VariableEncryptionPlugin plugin = new VariableEncryptionPlugin();

        PropertyHelper.applyProperties(plugin, properties);

        KeyProvider provider = plugin.validate();
        assertThat(provider.activeKeyId()).isEqualTo("k0");
        assertThat(provider.key("k0")).isNotNull();
    }

    @Test
    void malformedTextIsRefusedWithoutEchoingTheValue() {
        for (Map<String, String> bad :
                List.of(Map.of("keysLines", "s3cr3t-without-equals"), Map.of("keysLines", "k=1\nk=s3cr3t"))) {
            Throwable failure =
                    catchThrowable(() -> PropertyHelper.applyProperties(new VariableEncryptionPlugin(), bad));
            assertThat(failure).isNotNull();
            StringBuilder all = new StringBuilder();
            for (Throwable t = failure; t != null; t = t.getCause()) {
                all.append(t.getMessage()).append('\n');
            }
            assertThat(all).doesNotContain("s3cr3t");
        }
    }

    /** Class guard: a setting of a type the engine cannot convert needs a text setter, or is declared code-only. */
    @Test
    void everySettingOfAnUnconvertibleTypeHasATextSetterOrIsCodeOnly() {
        List<String> missing = new ArrayList<>();
        for (Method setter : VariableEncryptionPlugin.class.getMethods()) {
            if (!setter.getName().startsWith("set")
                    || setter.getParameterCount() != 1
                    || CONVERTIBLE.contains(setter.getParameterTypes()[0])
                    || CODE_ONLY.contains(setter.getName())) {
                continue;
            }
            boolean hasText = false;
            for (Method other : VariableEncryptionPlugin.class.getMethods()) {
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
        for (Method m : VariableEncryptionPlugin.class.getMethods()) {
            if (m.getName().startsWith("set") && m.getParameterCount() == 1) {
                byName.merge(m.getName(), 1, Integer::sum);
            }
        }
        assertThat(byName)
                .allSatisfy((name, count) -> assertThat(count).as(name).isEqualTo(1));
    }
}

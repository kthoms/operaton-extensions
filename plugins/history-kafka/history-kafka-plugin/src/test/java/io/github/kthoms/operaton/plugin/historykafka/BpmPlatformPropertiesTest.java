/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historykafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;

/**
 * What {@code bpm-platform.xml} can configure: the engine applies a plugin's properties with
 * {@link PropertyHelper#applyProperties}, which converts only int, long, float and boolean and passes everything else
 * as a String to a single, non-overloaded setter.
 */
class BpmPlatformPropertiesTest {

    private static final Set<Class<?>> CONVERTIBLE =
            Set.of(String.class, int.class, long.class, float.class, boolean.class);

    /** Settings that are objects and can only be set from code; the README says so. */
    private static final Set<String> CODE_ONLY = Set.of("setProducer");

    @Test
    void everyDocumentedSettingCanBeAppliedLikeTheEngineDoes() {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("bootstrapServers", "broker:9092");
        properties.put(
                "producerPropertiesLines",
                "security.protocol=SASL_SSL\n# a comment\n\nclient.dns.lookup = use_all_dns_ips");
        properties.put("topic", "history");
        properties.put("topicPrefix", "h.");
        properties.put("topicMappingLines", "process-instance=pi\ntask-instance.complete=done");
        properties.put("eventTypesCsv", "process-instance, task-instance.complete");
        properties.put("formatName", "cloudevents");
        properties.put("cloudEventsSource", "urn:test");
        properties.put("failurePolicyName", "log-and-count");
        properties.put("sendModeName", "SYNC");
        properties.put("sendTimeoutMillis", "1500");
        properties.put("afterCommitQueueCapacity", "250");
        properties.put("keepDatabaseHandler", "false");
        properties.put("includeVariableValues", "true");
        HistoryKafkaPlugin plugin = new HistoryKafkaPlugin();

        PropertyHelper.applyProperties(plugin, properties);

        HistoryKafkaOptions options = plugin.validate();
        assertThat(options.topic()).isEqualTo("history");
        assertThat(options.topicPrefix()).isEqualTo("h.");
        assertThat(options.topicMapping())
                .containsOnly(Map.entry("process-instance", "pi"), Map.entry("task-instance.complete", "done"));
        assertThat(options.eventTypes()).containsExactlyInAnyOrder("process-instance", "task-instance.complete");
        assertThat(options.format()).isEqualTo(PayloadFormat.CLOUDEVENTS);
        assertThat(options.source()).isEqualTo("urn:test");
        assertThat(options.failurePolicy()).isEqualTo(FailurePolicy.LOG_AND_COUNT);
        assertThat(options.sendMode()).isEqualTo(SendMode.SYNC);
        assertThat(options.sendTimeout()).hasMillis(1500);
        assertThat(options.afterCommitQueueCapacity()).isEqualTo(250);
        assertThat(options.includeVariableValues()).isTrue();
    }

    /** The engine's own parser reads the file; the plugin is configured with what comes out, as the container does. */
    @Test
    void aRealBpmPlatformXmlConfiguresThePlugin() {
        System.setProperty("history.kafka.test.brokers", "kafka-1:9092,kafka-2:9092");
        try {
            String xml = """
                    <bpm-platform xmlns="http://www.operaton.org/schema/1.0/BpmPlatform">
                      <job-executor><job-acquisition name="default"/></job-executor>
                      <process-engine name="default">
                        <job-acquisition>default</job-acquisition>
                        <plugins><plugin>
                          <class>io.github.kthoms.operaton.plugin.historykafka.HistoryKafkaPlugin</class>
                          <properties>
                            <property name="bootstrapServers">${history.kafka.test.brokers}</property>
                            <property name="topicMappingLines">
                              process-instance=pi
                              task-instance.complete=done
                            </property>
                            <property name="eventTypesCsv">process-instance, task-instance.complete</property>
                            <property name="formatName">cloudevents</property>
                            <property name="sendModeName">sync</property>
                            <property name="sendTimeoutMillis">2500</property>
                          </properties>
                        </plugin></plugins>
                      </process-engine>
                    </bpm-platform>
                    """;
            Map<String, String> properties = BpmPlatformXmlSupport.pluginProperties(xml);
            // ${...} is resolved against the system properties
            assertThat(properties).containsEntry("bootstrapServers", "kafka-1:9092,kafka-2:9092");
            HistoryKafkaPlugin plugin = new HistoryKafkaPlugin();

            PropertyHelper.applyProperties(plugin, properties);

            HistoryKafkaOptions options = plugin.validate();
            assertThat(options.format()).isEqualTo(PayloadFormat.CLOUDEVENTS);
            assertThat(options.sendMode()).isEqualTo(SendMode.SYNC);
            assertThat(options.sendTimeout()).hasMillis(2500);
            assertThat(options.topicMapping())
                    .containsOnly(Map.entry("process-instance", "pi"), Map.entry("task-instance.complete", "done"));
            assertThat(options.eventTypes()).containsExactlyInAnyOrder("process-instance", "task-instance.complete");
        } finally {
            System.clearProperty("history.kafka.test.brokers");
        }
    }

    @Test
    void numbersAreNotTrimmedSoPaddingFailsLoudly() {
        String xml = """
                <bpm-platform xmlns="http://www.operaton.org/schema/1.0/BpmPlatform">
                  <job-executor><job-acquisition name="default"/></job-executor>
                  <process-engine name="default">
                    <job-acquisition>default</job-acquisition>
                    <plugins><plugin>
                      <class>io.github.kthoms.operaton.plugin.historykafka.HistoryKafkaPlugin</class>
                      <properties><property name="sendTimeoutMillis"> 2500 </property></properties>
                    </plugin></plugins>
                  </process-engine>
                </bpm-platform>
                """;
        Map<String, String> properties = BpmPlatformXmlSupport.pluginProperties(xml);
        assertThat(properties).containsEntry("sendTimeoutMillis", " 2500 ");
        assertThatThrownBy(() -> PropertyHelper.applyProperties(new HistoryKafkaPlugin(), properties))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void producerPropertiesFromTextReachTheProducerConfiguration() {
        HistoryKafkaPlugin plugin = new HistoryKafkaPlugin();
        PropertyHelper.applyProperties(
                plugin,
                Map.of(
                        "producerPropertiesLines",
                        "bootstrap.servers=a:1,b:2\nsasl.jaas.config=Login required user=\"x\";"));

        assertThat(plugin.validate()).isNotNull(); // bootstrap.servers came from the text
        PropertyHelper.applyProperties(
                plugin, Map.of("producerPropertiesLines", "bootstrap.servers=a:1\nvalue.serializer=x"));
        assertThatThrownBy(plugin::validate).hasMessageContaining("value.serializer");
    }

    @Test
    void malformedTextIsRefusedWithoutEchoingTheValue() {
        HistoryKafkaPlugin plugin = new HistoryKafkaPlugin();
        for (Map<String, String> bad : List.of(
                Map.of("producerPropertiesLines", "sasl.password-is-s3cr3t"),
                Map.of("producerPropertiesLines", "a=1\na=s3cr3t"),
                Map.of("eventTypesCsv", "process-instance,,s3cr3t"),
                Map.of("formatName", "s3cr3t"),
                Map.of("sendModeName", "s3cr3t"))) {
            Throwable failure =
                    org.assertj.core.api.Assertions.catchThrowable(() -> PropertyHelper.applyProperties(plugin, bad));
            assertThat(failure).isNotNull();
            assertThat(allMessages(failure)).doesNotContain("s3cr3t");
        }
    }

    private static String allMessages(Throwable failure) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            all.append(t.getMessage()).append('\n');
        }
        return all.toString();
    }

    /** Class guard: a setting of a type the engine cannot convert needs a text setter, or is declared code-only. */
    @Test
    void everySettingOfAnUnconvertibleTypeHasATextSetterOrIsCodeOnly() {
        List<String> missing = new ArrayList<>();
        for (Method setter : HistoryKafkaPlugin.class.getMethods()) {
            if (!setter.getName().startsWith("set")
                    || setter.getParameterCount() != 1
                    || CONVERTIBLE.contains(setter.getParameterTypes()[0])
                    || CODE_ONLY.contains(setter.getName())) {
                continue;
            }
            boolean hasText = false;
            for (Method other : HistoryKafkaPlugin.class.getMethods()) {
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
    void textSettersHaveDistinctNamesSoTheEngineFindsASingleSetter() {
        Map<String, Integer> byName = new LinkedHashMap<>();
        for (Method m : HistoryKafkaPlugin.class.getMethods()) {
            if (m.getName().startsWith("set") && m.getParameterCount() == 1) {
                byName.merge(m.getName(), 1, Integer::sum);
            }
        }
        assertThat(byName)
                .allSatisfy((name, count) -> assertThat(count).as(name).isEqualTo(1));
    }
}

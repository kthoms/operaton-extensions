/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.variable.serializer.IntegerValueSerializer;
import org.operaton.bpm.engine.impl.variable.serializer.ValueFields;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.value.IntegerValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;
import org.slf4j.LoggerFactory;

/**
 * ERR-9 on the delegate path: Solr confirmed a {@code solr-add}, then the engine cannot store the count variable. The
 * task must not fail (a job retry would write the document again): the instance goes on, the document is stored, the
 * variable is not set and one warning says so.
 */
class SolrDelegateConfirmedWriteIT {

    /** Refuses to store an Integer, as an engine whose variable store rejects the value would. */
    static final class RefusingIntegerSerializer extends IntegerValueSerializer {
        @Override
        public void writeValue(IntegerValue value, ValueFields valueFields) {
            throw new IllegalStateException("the variable store refuses this value");
        }
    }

    static SolrPlugin plugin;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                plugin = new SolrPlugin();
                plugin.setConnections(Map.of("default", SolrSupport.properties()));
                configuration.setCustomPreVariableSerializers(List.of(new RefusingIntegerSerializer()));
                configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(plugin);
            })
            .build();

    @AfterAll
    static void close() {
        plugin.close();
    }

    @Test
    @Deployment(resources = "bpmn/solr-confirmed-write.bpmn")
    void aVariableThatCannotBeSetAfterAConfirmedWriteDoesNotFailTheTask() {
        String p = SolrSupport.uniquePrefix();
        Logger logger = (Logger)
                LoggerFactory.getLogger("io.github.kthoms.operaton.connector.solr.delegate.AbstractSolrDelegate");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "confirmed-write", Map.of("document", Map.of("id", p + "doc", "status_s", "new")));

            // the instance continued to its wait state
            assertThat(engine.getRuntimeService()
                            .createExecutionQuery()
                            .processInstanceId(instance.getId())
                            .activityId("wait")
                            .count())
                    .isEqualTo(1);
            // Solr has the document
            assertThat(SolrSupport.document(SolrSupport.COLLECTION, p + "doc")
                            .prop("status_s")
                            .stringValue())
                    .isEqualTo("new");
            // the count variable is not set, not even in history
            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "indexed"))
                    .isNull();
            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("indexed")
                            .count())
                    .isZero();
            // exactly one warning, which names the operation and the variable but not the exception message
            List<ILoggingEvent> warnings = appender.list.stream()
                    .filter(e -> e.getLevel() == Level.WARN)
                    .toList();
            assertThat(warnings).hasSize(1);
            assertThat(warnings.get(0).getFormattedMessage())
                    .isEqualTo("solr-add was applied, but variable 'indexed' could not be set"
                            + " (java.lang.IllegalStateException); the variable is not set and the task goes on");
        } finally {
            logger.detachAppender(appender);
        }
    }
}

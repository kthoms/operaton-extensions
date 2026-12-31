/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static io.github.kthoms.operaton.connector.vault.EngineSupport.inputs;
import static io.github.kthoms.operaton.connector.vault.EngineSupport.outputs;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.slf4j.LoggerFactory;

/**
 * ERR-9 on the embedded engine: Vault confirmed a KV write (HTTP 200) with an answer the connector
 * cannot read. The step completes, the output {@code version} stays unset, and a WARN names the call;
 * failing would make the job retry write a second version.
 */
class VaultWriteConfirmationTest {

    static final FakeVault FAKE = new FakeVault();

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                VaultConnectorPlugin plugin = new VaultConnectorPlugin();
                plugin.setConnections(Map.of("default", FAKE.connection()));
                configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(plugin);
            })
            .build();

    final EngineSupport support = new EngineSupport(engine);

    @AfterAll
    static void stop() {
        FAKE.close();
    }

    @Test
    void anUnreadableConfirmationCompletesTheStepAndLeavesTheVersionUnset() {
        FAKE.on("/v1/secret/data/orders/o-1", 200, "<html>proxy says ok</html>");
        Logger logger = (Logger) LoggerFactory.getLogger(VaultClient.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            support.deploy(Processes.process("confirm")
                    .connector(
                            "vault-kv-write",
                            inputs("path", "orders/o-1", "data", Map.of("status", "paid")),
                            outputs("written", "${version}"))
                    .userTask("next"));

            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("confirm");

            assertThat(engine.getTaskService()
                            .createTaskQuery()
                            .processInstanceId(instance.getId())
                            .taskDefinitionKey("next")
                            .count())
                    .isEqualTo(1);
            assertThat(engine.getRuntimeService().getVariables(instance.getId()))
                    .containsEntry("written", null);
            assertThat(FAKE.requests).hasSize(1);
            assertThat(logs.list)
                    .extracting(ILoggingEvent::getFormattedMessage)
                    .containsExactly("Vault KV write of 'secret/orders/o-1' (connection 'default') answered HTTP 200"
                            + " without a readable data.version; the write is done, the output 'version' stays unset");
        } finally {
            logger.detachAppender(logs);
        }
    }
}

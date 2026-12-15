/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * A broker that is down (every send takes about three seconds to fail) with the {@code THROW} mode: the committing
 * thread never waits for it, and a send that fails on a sender thread is only logged, it never fails the command.
 */
@Deployment(resources = "bpmn/produce-connector.bpmn")
class AfterCommitOutageTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final List<String> REJECTED = new CopyOnWriteArrayList<>();
    static final List<String> HANDLER_THREW = new CopyOnWriteArrayList<>();

    static final KafkaConnectorPlugin PLUGIN = DownBroker.plugin(FAILED, REJECTED, HANDLER_THREW);

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @Test
    void theCommittingThreadDoesNotWaitForTheBrokerAndASenderThreadFailureNeverFailsTheCommand() {
        RuntimeService runtime = engine.getRuntimeService();
        long begin = System.nanoTime();

        runtime.startProcessInstanceByKey(
                "produce-connector",
                "down-one",
                Variables.putValue("topic", "down-one").putValue("payload", "x"));

        // the send needs 3 s to fail; the command that committed it returned long before
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofMillis(2500));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("down-one")
                        .finished()
                        .count())
                .isEqualTo(1);
        await().atMost(Duration.ofSeconds(60)).until(() -> FAILED.contains("down-one"));
        // THROW did not make the failed send throw on its thread: nobody is waiting for it
        assertThat(HANDLER_THREW).isEmpty();
        assertThat(REJECTED).isEmpty();
    }
}

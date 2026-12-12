/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnectionConfig;
import io.github.kthoms.operaton.connector.redis.connection.RedisOperationException;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureMode;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * An {@code AFTER_COMMIT} {@code UNLOCK} runs on the committing thread, so with Redis down and {@code THROW} the
 * failure reaches the caller of the committed command, as it did in 0.1.x.
 */
@Deployment(resources = "bpmn/unlock-only.bpmn")
class AfterCommitUnlockThrowTest {

    static final HangingEndpoint HANGING = new HangingEndpoint();
    static final RedisConnectorPlugin PLUGIN = plugin(DeliveryFailureMode.THROW);

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
        HANGING.close();
    }

    private static RedisConnectorPlugin plugin(DeliveryFailureMode mode) {
        RedisConnectorPlugin plugin = new RedisConnectorPlugin();
        plugin.setConnections(Map.of(
                "main",
                RedisConnectionConfig.builder("main")
                        .host("localhost")
                        .port(HANGING.port())
                        .connectTimeout(Duration.ofSeconds(1))
                        .commandTimeout(Duration.ofSeconds(2))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setDeliveryFailureMode(mode);
        return plugin;
    }

    @Test
    void aFailedUnlockIsThrownToTheCallerOfTheCommittedCommandInThrowMode() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "unlock-only",
                                "unlock",
                                Variables.putValue("lockKey", "k").putValue("lockToken", "t")))
                .isInstanceOf(RedisOperationException.class);

        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("unlock")
                        .finished()
                        .count())
                .as("the process state is committed although the call threw")
                .isEqualTo(1);
    }
}

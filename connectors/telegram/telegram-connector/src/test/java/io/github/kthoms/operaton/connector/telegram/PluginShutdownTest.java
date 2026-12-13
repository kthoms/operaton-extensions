/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig.InboundMode;
import io.github.kthoms.operaton.connector.telegram.inbound.InboundRoute;
import io.github.kthoms.operaton.connector.telegram.inbound.UpdateType;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * Closing the plugin while the thread that handles an update is inside an engine call that needs the bot registry:
 * closing must not hold a lock that the registry lookup needs, and the registry must outlive the handler.
 */
class PluginShutdownTest {

    private FakeBotApi api;
    private ProcessEngine engine;
    private TelegramConnectorPlugin plugin;

    @AfterEach
    void shutDown() {
        plugin.close();
        engine.close();
        api.close();
    }

    @Test
    void closeWhileAnUpdateHandlerLooksUpTheRegistryFinishesLongBeforeTheShutdownTimeout() throws Exception {
        LookupDelegate.reset();
        api = new FakeBotApi();
        TelegramBotConfig bot = Engines.bot(api, "111:shutdown-token");
        bot.setInboundMode(InboundMode.POLLING);
        InboundRoute route = InboundSupport.route("block", UpdateType.MESSAGE);
        route.setTextPattern("/block");
        route.setAllowedChatIds(List.of(42L));
        route.setStartProcess("blocked-lookup");
        plugin = Engines.plugin(Map.of("main", bot), List.of(route));
        // the shutdown timeout is 10 s: a close that waits for it fails the bounds below
        plugin.setShutdownTimeout(Duration.ofSeconds(10));
        engine = Engines.build(plugin);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/blocked-lookup.bpmn")
                .deploy();

        api.addUpdate(InboundSupport.message(1, 42, 7, "alice", "/block"));
        assertThat(LookupDelegate.entered.await(30, TimeUnit.SECONDS)).isTrue();

        long start = System.nanoTime();
        Thread closer = new Thread(plugin::close, "test-closer");
        closer.start();
        closer.join(15_000);

        assertThat(closer.isAlive()).as("close() still waiting after 15 s").isFalse();
        Duration closing = Duration.ofNanos(System.nanoTime() - start);
        assertThat(closing).isLessThan(Duration.ofSeconds(8));
        // the handler's lookup did not wait for the stop, and it found the registry
        assertThat(LookupDelegate.lookupMillis).isBetween(0L, 3_000L);
        assertThat(LookupDelegate.LOOKUP_FAILURE.get()).isNull();
        // a closed plugin refuses new lookups
        assertThatThrownBy(plugin::getRegistry)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        // the handler finished its engine call
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("blocked-lookup")
                        .finished()
                        .count())
                .isEqualTo(1);
    }
}

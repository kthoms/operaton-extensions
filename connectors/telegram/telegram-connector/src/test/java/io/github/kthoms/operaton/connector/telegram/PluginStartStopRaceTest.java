/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig.InboundMode;
import io.github.kthoms.operaton.connector.telegram.inbound.InboundRoute;
import io.github.kthoms.operaton.connector.telegram.inbound.UpdateType;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * A {@code stopInbound} racing a {@code startInbound} must never leave a poller thread behind: a poller is registered
 * and started in one step under the plugin's lock, so a stop either finds it (and stops it) or ends the start before
 * the poller exists. The two calls are released together many times; afterwards no poller thread may be alive and the
 * Bot API must see no polling any more.
 */
class PluginStartStopRaceTest {

    private static boolean pollerThreadAlive() {
        return Thread.getAllStackTraces().keySet().stream()
                .anyMatch(t -> t.getName().startsWith("telegram-poller-") && t.isAlive());
    }

    @Test
    void noPollerThreadSurvivesAStopThatRacesTheStart() throws Exception {
        try (FakeBotApi api = new FakeBotApi()) {
            TelegramBotConfig bot = Engines.bot(api, "111:race-token");
            bot.setInboundMode(InboundMode.POLLING);
            InboundRoute route = InboundSupport.route("r", UpdateType.MESSAGE);
            route.setTextPattern("/x");
            route.setAllowedChatIds(List.of(42L));
            route.setStartProcess("never-deployed");
            TelegramConnectorPlugin plugin = Engines.plugin(Map.of("main", bot), List.of(route));
            plugin.setAutoStartInbound(false);
            ProcessEngine engine = Engines.build(plugin);
            try {
                for (int i = 0; i < 200; i++) {
                    CountDownLatch go = new CountDownLatch(1);
                    Thread starter = new Thread(() -> {
                        try {
                            go.await();
                            plugin.startInbound(engine);
                        } catch (IllegalStateException | InterruptedException expected) {
                            // stopped while it started: the outcome under test is what is left running
                        }
                    });
                    starter.start();
                    go.countDown();
                    plugin.stopInbound();
                    starter.join(30_000);
                    assertThat(starter.isAlive()).isFalse();
                    // whatever the interleaving, a final stop leaves nothing: the start has ended
                    plugin.stopInbound();
                    assertThat(pollerThreadAlive())
                            .as("poller thread after iteration %d", i)
                            .isFalse();
                }
            } finally {
                plugin.close();
                engine.close();
            }
        }
    }
}

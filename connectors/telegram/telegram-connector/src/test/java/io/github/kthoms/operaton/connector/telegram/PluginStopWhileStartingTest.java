/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig.InboundMode;
import io.github.kthoms.operaton.connector.telegram.inbound.InboundRoute;
import io.github.kthoms.operaton.connector.telegram.inbound.UpdateType;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * {@code stopInbound} while {@code startInbound} is registering a webhook: the start ends early (no later bot is
 * started), and no second start is accepted while the first one is still running.
 */
class PluginStopWhileStartingTest {

    private FakeBotApi api;
    private ProcessEngine engine;
    private TelegramConnectorPlugin plugin;

    @AfterEach
    void shutDown() {
        plugin.close();
        engine.close();
        api.close();
    }

    /** A route for a bot, so that the bot may take part in the inbound side; the tests send it no update. */
    private static InboundRoute routeFor(String bot) {
        InboundRoute route = InboundSupport.route("route-" + bot, UpdateType.MESSAGE);
        route.setBot(bot);
        route.setTextPattern("/never");
        route.setAllowedChatIds(List.of(42L));
        route.setStartProcess("never-deployed");
        return route;
    }

    @Test
    void stopDuringStartEndsTheStartEarlyAndASecondStartIsRefusedWhileItRuns() throws Exception {
        api = new FakeBotApi();
        TelegramBotConfig first = Engines.bot(api, "111:first-token");
        first.setInboundMode(InboundMode.POLLING);
        TelegramBotConfig second = Engines.bot(api, "222:second-token");
        second.setInboundMode(InboundMode.WEBHOOK);
        second.setWebhookSecretToken("s3cret_token-1");
        second.setWebhookUrl("https://bots.example/telegram/webhook/second");
        TelegramBotConfig third = Engines.bot(api, "333:third-token");
        third.setInboundMode(InboundMode.POLLING);
        // the Bot API holds the registration of the second bot for 4 s
        api.script("setWebhook", 200, "{\"ok\":true,\"result\":true}", 4_000);
        Map<String, TelegramBotConfig> bots = new LinkedHashMap<>();
        bots.put("first", first);
        bots.put("second", second);
        bots.put("third", third);
        plugin = Engines.plugin(bots, List.of(routeFor("first"), routeFor("second"), routeFor("third")));
        plugin.setAutoStartInbound(false);
        engine = Engines.build(plugin);

        AtomicReference<Throwable> startFailure = new AtomicReference<>();
        Thread starter = new Thread(
                () -> {
                    try {
                        plugin.startInbound(engine);
                    } catch (RuntimeException e) {
                        startFailure.set(e);
                    }
                },
                "test-starter");
        starter.setDaemon(true);
        starter.start();
        // the first bot polls, the second is registered and blocked in its webhook registration
        await().atMost(Duration.ofSeconds(30))
                .until(() -> plugin.poller("first").isPresent());
        await().atMost(Duration.ofSeconds(30))
                .until(() -> !api.calls("setWebhook").isEmpty());

        plugin.stopInbound();
        assertThat(plugin.poller("first")).isEmpty();
        assertThat(plugin.webhookHandler("second")).isEmpty();
        assertThat(starter.isAlive()).isTrue();

        // the first start is still running: no second start, although the stop already cleared the tables
        assertThatThrownBy(() -> plugin.startInbound(engine))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already starting");

        starter.join(60_000);

        assertThat(starter.isAlive()).isFalse();
        assertThat(startFailure.get()).isInstanceOf(IllegalStateException.class).hasMessageContaining("stopped while");
        // the third bot was never started, and nothing is left running
        assertThat(plugin.poller("third")).isEmpty();
        assertThat(api.countWhere("getUpdates", call -> call.token().equals("333:third-token")))
                .isZero();
        assertThat(plugin.poller("first")).isEmpty();
    }
}

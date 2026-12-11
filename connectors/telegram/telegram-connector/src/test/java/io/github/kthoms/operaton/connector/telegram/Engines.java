/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** Builds embedded H2 engines with the Connect plugin and the Telegram plugin. */
final class Engines {

    private Engines() {}

    /** A bot against a {@link FakeBotApi}, with timeouts and backoffs short enough for tests. */
    static TelegramBotConfig bot(FakeBotApi api, String token) {
        TelegramBotConfig bot = new TelegramBotConfig();
        bot.setToken(token);
        bot.setBaseUrl(api.url());
        bot.setRequestTimeout(java.time.Duration.ofSeconds(5));
        bot.setPollTimeout(java.time.Duration.ZERO);
        bot.setRetryBackoff(java.time.Duration.ofMillis(20));
        bot.setMaxRetryBackoff(java.time.Duration.ofMillis(100));
        return bot;
    }

    static ProcessEngine build(TelegramConnectorPlugin plugin) {
        return build(plugin, false);
    }

    /** An engine with Spin's JSON serializer as well (long texts become JSON object values). */
    static ProcessEngine buildWithSpin(TelegramConnectorPlugin plugin) {
        return build(plugin, true);
    }

    private static ProcessEngine build(TelegramConnectorPlugin plugin, boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("telegram-" + System.nanoTime());
        configuration.setJdbcUrl("jdbc:h2:mem:telegram-" + System.nanoTime() + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.setProcessEnginePlugins(
                spin
                        ? List.of(
                                new ConnectProcessEnginePlugin(),
                                new org.operaton.spin.plugin.impl.SpinProcessEnginePlugin(),
                                plugin)
                        : List.of(new ConnectProcessEnginePlugin(), plugin));
        return configuration.buildProcessEngine();
    }

    static TelegramConnectorPlugin plugin(
            Map<String, TelegramBotConfig> bots,
            List<io.github.kthoms.operaton.connector.telegram.inbound.InboundRoute> routes) {
        TelegramConnectorPlugin plugin = new TelegramConnectorPlugin();
        plugin.setBots(bots);
        plugin.setRoutes(routes);
        return plugin;
    }
}

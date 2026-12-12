/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.inbound;

import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig;
import io.github.kthoms.operaton.connector.telegram.TelegramBotRegistry;
import io.github.kthoms.operaton.connector.telegram.TelegramClient;
import io.github.kthoms.operaton.connector.telegram.TelegramException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/** The validated routes of all bots, grouped by bot. Immutable. */
public final class InboundRoutes {

    private final TelegramBotRegistry registry;
    private final Map<String, List<CompiledRoute>> byBot;

    private InboundRoutes(TelegramBotRegistry registry, Map<String, List<CompiledRoute>> byBot) {
        this.registry = registry;
        this.byBot = byBot;
    }

    /**
     * Validates the routes against the bots.
     *
     * @throws TelegramException for an invalid route, a duplicate id, a route of a bot that does not receive updates, or
     *     a bot that receives updates and has no route
     */
    public static InboundRoutes compile(TelegramBotRegistry registry, List<InboundRoute> routes) {
        Map<String, List<CompiledRoute>> byBot = new LinkedHashMap<>();
        Set<String> ids = new HashSet<>();
        for (InboundRoute route : routes) {
            String bot = registry.resolve(route.getBot());
            CompiledRoute compiled = route.validate(bot);
            if (!ids.add(compiled.id())) {
                throw new TelegramException("Telegram route '" + compiled.id() + "' is defined twice");
            }
            if (registry.config(bot).getInboundMode() == TelegramBotConfig.InboundMode.NONE) {
                throw new TelegramException("Telegram route '" + compiled.id() + "' belongs to bot '" + bot
                        + "', which has inbound-mode none: set inbound-mode to polling or webhook");
            }
            byBot.computeIfAbsent(bot, b -> new ArrayList<>()).add(compiled);
        }
        for (String bot : registry.names()) {
            if (registry.config(bot).getInboundMode() != TelegramBotConfig.InboundMode.NONE
                    && !byBot.containsKey(bot)) {
                throw new TelegramException("Telegram bot '" + bot + "' has inbound-mode "
                        + registry.config(bot).getInboundMode().name().toLowerCase(Locale.ROOT)
                        + " but no route handles its updates");
            }
        }
        return new InboundRoutes(registry, byBot);
    }

    /** The dispatcher of a bot. */
    public UpdateDispatcher dispatcher(
            String bot,
            TelegramClient client,
            RuntimeService runtimeService,
            ProcessEngineConfigurationImpl engineConfiguration,
            int limit) {
        return new UpdateDispatcher(
                bot,
                client,
                byBot.getOrDefault(bot, List.of()),
                runtimeService,
                engineConfiguration,
                limit,
                registry.config(bot).getSeenUpdates());
    }
}

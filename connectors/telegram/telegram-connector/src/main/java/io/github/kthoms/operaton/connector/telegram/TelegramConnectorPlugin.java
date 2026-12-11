/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig.InboundMode;
import io.github.kthoms.operaton.connector.telegram.inbound.InboundRoute;
import io.github.kthoms.operaton.connector.telegram.inbound.InboundRoutes;
import io.github.kthoms.operaton.connector.telegram.inbound.TelegramWebhookHandler;
import io.github.kthoms.operaton.connector.telegram.inbound.UpdateDispatcher;
import io.github.kthoms.operaton.connector.telegram.inbound.UpdatePoller;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Engine plugin that gives the {@code telegram} connector and {@link
 * io.github.kthoms.operaton.connector.telegram.delegate.TelegramDelegate} their named bots, and runs the inbound side:
 * long polling per bot, and the webhook handlers a web layer calls.
 *
 * <pre>{@code
 * TelegramBotConfig ops = new TelegramBotConfig();
 * ops.setToken(System.getenv("TELEGRAM_BOT_TOKEN"));
 * ops.setDefaultChatId("-1001234567890");
 * TelegramConnectorPlugin plugin = new TelegramConnectorPlugin();
 * plugin.setBots(Map.of("ops", ops));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>The inbound side starts when the engine has been built ({@link #setAutoStartInbound(boolean)} turns that off for
 * hosts that start it later, as the Spring Boot starter does) and stops with {@link #close()}. Thread-safe once the
 * engine is built: lifecycle changes are synchronized.
 */
public class TelegramConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(TelegramConnectorPlugin.class);

    private Map<String, TelegramBotConfig> bots = new LinkedHashMap<>();
    private String defaultBot;
    private int stringVariableLimit = TelegramBotRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private List<InboundRoute> routes = new ArrayList<>();
    private boolean autoStartInbound = true;
    private Duration shutdownTimeout = Duration.ofSeconds(10);

    private TelegramBotRegistry registry;
    private InboundRoutes compiledRoutes;
    private final Map<String, UpdatePoller> pollers = new LinkedHashMap<>();
    private final Map<String, TelegramWebhookHandler> webhooks = new LinkedHashMap<>();
    private boolean inboundStarted;

    public TelegramConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public TelegramConnectorPlugin(TelegramBotRegistry registry) {
        this.registry = registry;
    }

    /** The bot configurations by name. */
    public void setBots(Map<String, TelegramBotConfig> bots) {
        this.bots = new LinkedHashMap<>(bots);
    }

    /** The bot used when a call names none; optional when exactly one bot is configured. */
    public void setDefaultBot(String defaultBot) {
        this.defaultBot = defaultBot;
    }

    /**
     * Longest text taken from an update (the {@code text} and {@code group:} values a route maps) that is stored as a
     * string variable, 1 to 4000. Longer text is never cut: a variable becomes an object value in the JSON data format
     * (needs the engine's JSON serializer, else the update is refused), a correlation key is refused. Default 2000, the width of the engine's text column ACT_RU_VARIABLE.TEXT_ on
     * Oracle; the other supported databases hold 4000. A value outside 1 to 4000 stops the engine at startup. With a
     * ready registry, set it on the registry instead.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    /** The inbound routes; see {@link InboundRoute}. */
    public void setRoutes(List<InboundRoute> routes) {
        this.routes = new ArrayList<>(routes);
    }

    /**
     * Whether the inbound side starts when the engine has been built (default) or when {@link #startInbound} is called.
     * Telegram keeps the updates that arrived while the engine was down and delivers them at the first poll: deploy the
     * processes the routes start before the inbound side starts (set this to {@code false} and call {@link #startInbound}
     * after the deployment when processes are deployed after the engine is built), or a backlog update for a process
     * that is not deployed yet fails {@code max-handling-attempts} times and is dropped. A plain engine has no close
     * hook for plugins: call {@link #close()} before closing the engine, or the poller keeps running.
     */
    public void setAutoStartInbound(boolean autoStartInbound) {
        this.autoStartInbound = autoStartInbound;
    }

    /** How long stopping waits for an update in progress, default 10 s. */
    public void setShutdownTimeout(Duration shutdownTimeout) {
        this.shutdownTimeout = shutdownTimeout;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new TelegramBotRegistry(bots, defaultBot, stringVariableLimit);
        } else if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new IllegalStateException("string-variable-limit " + stringVariableLimit
                    + " was set on the plugin, but the plugin was given a ready registry with string-variable-limit "
                    + registry.stringVariableLimit()
                    + "; set the limit on the registry (the TelegramBotRegistry constructor) instead");
        }
        compiledRoutes = InboundRoutes.compile(registry, routes);
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized TelegramBotRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        if (autoStartInbound) {
            startInbound(processEngine);
        }
    }

    /**
     * Starts polling for the bots in {@code polling} mode and prepares the webhook handlers of the bots in {@code
     * webhook} mode (registering the webhook with Telegram when the bot has a {@code webhook-url}).
     *
     * @throws TelegramException when called twice, or when a webhook cannot be registered; whatever started is stopped
     */
    public synchronized void startInbound(ProcessEngine processEngine) {
        if (registry == null || compiledRoutes == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        if (inboundStarted) {
            throw new IllegalStateException("The Telegram inbound side is already started");
        }
        try {
            for (String bot : registry.names()) {
                TelegramBotConfig config = registry.config(bot);
                if (config.getInboundMode() == InboundMode.NONE) {
                    continue;
                }
                TelegramClient client = registry.bot(bot);
                UpdateDispatcher dispatcher = compiledRoutes.dispatcher(
                        bot,
                        client,
                        processEngine.getRuntimeService(),
                        (ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration(),
                        registry.stringVariableLimit());
                if (config.getInboundMode() == InboundMode.POLLING) {
                    UpdatePoller poller = new UpdatePoller(bot, client, dispatcher);
                    pollers.put(bot, poller);
                    poller.start();
                } else {
                    TelegramWebhookHandler handler =
                            new TelegramWebhookHandler(bot, config.getWebhookSecretToken(), dispatcher);
                    webhooks.put(bot, handler);
                    if (config.getWebhookUrl() != null
                            && !config.getWebhookUrl().isBlank()) {
                        client.setWebhook(
                                config.getWebhookUrl(), config.getWebhookSecretToken(), handler.allowedUpdates());
                        LOG.info("Telegram bot '{}': webhook registered", bot);
                    } else {
                        LOG.info(
                                "Telegram bot '{}': expecting webhook deliveries (no webhook-url, register it yourself)",
                                bot);
                    }
                }
            }
            inboundStarted = true;
        } catch (RuntimeException e) {
            stopInbound();
            throw e;
        }
    }

    /** Stops polling and refuses further webhook deliveries; a no-op when nothing runs. */
    public synchronized void stopInbound() {
        pollers.forEach((bot, poller) -> {
            if (!poller.stop(shutdownTimeout)) {
                LOG.error("Telegram bot '{}': the poller did not stop within {}", bot, shutdownTimeout);
            }
        });
        pollers.clear();
        webhooks.clear();
        inboundStarted = false;
    }

    /** The poller of a bot in polling mode, for diagnostics and tests. */
    public synchronized Optional<UpdatePoller> poller(String bot) {
        return Optional.ofNullable(pollers.get(bot));
    }

    /** The webhook handler of a bot in webhook mode; empty for another bot or while the inbound side is stopped. */
    public synchronized Optional<TelegramWebhookHandler> webhookHandler(String bot) {
        return Optional.ofNullable(webhooks.get(bot));
    }

    @Override
    public synchronized void close() {
        stopInbound();
        if (registry != null) {
            registry.close();
        }
    }
}

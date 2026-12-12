/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.spring;

import io.github.kthoms.operaton.connector.telegram.TelegramBotConfig;
import io.github.kthoms.operaton.connector.telegram.TelegramBotRegistry;
import io.github.kthoms.operaton.connector.telegram.inbound.InboundRoute;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.telegram.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.telegram")
public class TelegramConnectorProperties {

    /** Bot used when a call names none; optional when exactly one bot is configured. */
    private String defaultBot;

    /**
     * Longest text from an update stored as a string variable (1 to 4000). Longer text is never cut: a variable becomes
     * a JSON object value (needs Spin's JSON serializer, else the update is refused), a correlation key is refused.
     * Default 2000, the engine's text column on Oracle; 4000 fits the other databases.
     */
    private int stringVariableLimit = TelegramBotRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** How long stopping waits for an update in progress. */
    private Duration shutdownTimeout = Duration.ofSeconds(10);

    /** The named bots. */
    private Map<String, TelegramBotConfig> bots = new LinkedHashMap<>();

    /** The inbound routes. */
    private List<InboundRoute> routes = new ArrayList<>();

    private final Webhook webhook = new Webhook();

    public String getDefaultBot() {
        return defaultBot;
    }

    public void setDefaultBot(String defaultBot) {
        this.defaultBot = defaultBot;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Duration getShutdownTimeout() {
        return shutdownTimeout;
    }

    public void setShutdownTimeout(Duration shutdownTimeout) {
        this.shutdownTimeout = shutdownTimeout;
    }

    public Map<String, TelegramBotConfig> getBots() {
        return bots;
    }

    public void setBots(Map<String, TelegramBotConfig> bots) {
        this.bots = bots;
    }

    public List<InboundRoute> getRoutes() {
        return routes;
    }

    public void setRoutes(List<InboundRoute> routes) {
        this.routes = routes;
    }

    public Webhook getWebhook() {
        return webhook;
    }

    /** The webhook endpoint of a servlet web application. */
    public static class Webhook {

        /** Path prefix of the endpoint {@code <base-path>/{bot}}; must start with '/' and not end with it. */
        private String basePath = "/telegram/webhook";

        public String getBasePath() {
            return basePath;
        }

        public void setBasePath(String basePath) {
            this.basePath = basePath;
        }
    }
}

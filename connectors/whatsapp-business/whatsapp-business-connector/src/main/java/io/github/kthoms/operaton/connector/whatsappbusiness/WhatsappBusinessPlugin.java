/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import io.github.kthoms.operaton.connector.whatsappbusiness.inbound.WhatsappWebhookHandler;
import java.util.Optional;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code whatsapp-business-send} connector and {@link
 * io.github.kthoms.operaton.connector.whatsappbusiness.delegate.WhatsappDelegate} their account, and, when the app
 * secret and the webhook verify token are configured, creates the {@link WhatsappWebhookHandler} that a web layer calls
 * for the Meta webhook.
 *
 * <pre>{@code
 * WhatsappBusinessConfig config = new WhatsappBusinessConfig();
 * config.setAccessToken(System.getenv("WHATSAPP_ACCESS_TOKEN"));
 * config.setPhoneNumberId("106540352242922");
 * WhatsappBusinessPlugin plugin = new WhatsappBusinessPlugin();
 * plugin.setConfig(config);
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. The plugin owns no thread and no connection to close.
 */
public class WhatsappBusinessPlugin extends AbstractProcessEnginePlugin {

    private WhatsappBusinessConfig config = new WhatsappBusinessConfig();

    private volatile WhatsappAccount account;
    private volatile WhatsappWebhookHandler webhookHandler;

    public WhatsappBusinessPlugin() {}

    /** Uses an existing account (for example a Spring bean); its configuration is the plugin's. */
    public WhatsappBusinessPlugin(WhatsappAccount account) {
        this.account = account;
        this.config = account.config();
    }

    /** The settings; validated when the engine configuration is initialised. */
    public void setConfig(WhatsappBusinessConfig config) {
        this.config = config;
    }

    /** A copy of the settings. */
    public WhatsappBusinessConfig getConfig() {
        return config.copy();
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        if (account == null) {
            // fails the engine start with the setting named when the configuration is invalid (ERR-5)
            account = new WhatsappAccount(config);
        }
    }

    /**
     * The account, available after the engine configuration was initialised.
     *
     * @throws IllegalStateException when the plugin was not initialised by a process engine yet
     */
    public WhatsappAccount getAccount() {
        WhatsappAccount current = account;
        if (current == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return current;
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        WhatsappBusinessConfig settings = getAccount().config();
        if (settings.inboundConfigured()) {
            webhookHandler = new WhatsappWebhookHandler(settings, processEngine);
        }
    }

    /**
     * The webhook handler, present once the engine is built and the app secret and the webhook verify token are
     * configured.
     */
    public Optional<WhatsappWebhookHandler> webhookHandler() {
        return Optional.ofNullable(webhookHandler);
    }
}

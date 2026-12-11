/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.spring;

import io.github.kthoms.operaton.connector.telegram.TelegramConnectorPlugin;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.context.SmartLifecycle;

/**
 * Starts the inbound side (polling, webhook registration) once the application context is complete, so after the engine
 * and the auto-deployment, and stops it first on shutdown, before the engine goes away.
 */
class TelegramInboundLifecycle implements SmartLifecycle {

    private final TelegramConnectorPlugin plugin;
    private final ProcessEngine processEngine;
    private boolean running;

    TelegramInboundLifecycle(TelegramConnectorPlugin plugin, ProcessEngine processEngine) {
        this.plugin = plugin;
        this.processEngine = processEngine;
    }

    @Override
    public synchronized void start() {
        plugin.startInbound(processEngine);
        running = true;
    }

    @Override
    public synchronized void stop() {
        plugin.stopInbound();
        running = false;
    }

    @Override
    public synchronized boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 1000;
    }
}

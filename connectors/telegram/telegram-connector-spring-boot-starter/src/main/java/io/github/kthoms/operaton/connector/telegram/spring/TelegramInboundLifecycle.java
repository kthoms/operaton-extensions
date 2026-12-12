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
 *
 * <p>No lock of its own: the plugin serialises start and stop and lets a stop end a start that is still running, so a
 * shutdown during a slow start is not held up behind it.
 */
class TelegramInboundLifecycle implements SmartLifecycle {

    private final TelegramConnectorPlugin plugin;
    private final ProcessEngine processEngine;
    private volatile boolean running;

    TelegramInboundLifecycle(TelegramConnectorPlugin plugin, ProcessEngine processEngine) {
        this.plugin = plugin;
        this.processEngine = processEngine;
    }

    @Override
    public void start() {
        plugin.startInbound(processEngine);
        running = true;
    }

    @Override
    public void stop() {
        plugin.stopInbound();
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 1000;
    }
}

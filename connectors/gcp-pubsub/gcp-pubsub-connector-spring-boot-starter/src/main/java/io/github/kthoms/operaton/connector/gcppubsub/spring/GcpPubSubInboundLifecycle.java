/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.spring;

import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubConnectorPlugin;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.context.SmartLifecycle;

/**
 * Starts the Pub/Sub subscribers once the application context is complete (after the engine and the auto-deployment)
 * and stops them first on shutdown, before the engine and the Pub/Sub clients go away.
 *
 * <p>No lock of its own: the plugin serialises start and stop and lets a stop end a start that is still running, so a
 * shutdown during a slow start is not held up behind it.
 */
class GcpPubSubInboundLifecycle implements SmartLifecycle {

    private final GcpPubSubConnectorPlugin plugin;
    private final ProcessEngine processEngine;
    private volatile boolean running;

    GcpPubSubInboundLifecycle(GcpPubSubConnectorPlugin plugin, ProcessEngine processEngine) {
        this.plugin = plugin;
        this.processEngine = processEngine;
    }

    @Override
    public void start() {
        plugin.startConsumers(processEngine);
        running = true;
    }

    @Override
    public void stop() {
        plugin.stopConsumers();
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

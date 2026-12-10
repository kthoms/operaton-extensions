/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.spring;

import io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusConnectorPlugin;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.context.SmartLifecycle;

/**
 * Starts the Service Bus subscribers once the application context is complete (after the engine and the auto-deployment)
 * and stops them first on shutdown, before the engine and the Service Bus clients go away.
 */
class AzureServiceBusInboundLifecycle implements SmartLifecycle {

    private final AzureServiceBusConnectorPlugin plugin;
    private final ProcessEngine processEngine;
    private boolean running;

    AzureServiceBusInboundLifecycle(AzureServiceBusConnectorPlugin plugin, ProcessEngine processEngine) {
        this.plugin = plugin;
        this.processEngine = processEngine;
    }

    @Override
    public synchronized void start() {
        plugin.startConsumers(processEngine);
        running = true;
    }

    @Override
    public synchronized void stop() {
        plugin.stopConsumers();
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

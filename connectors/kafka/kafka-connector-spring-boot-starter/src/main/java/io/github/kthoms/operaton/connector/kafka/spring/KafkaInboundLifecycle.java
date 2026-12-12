/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka.spring;

import io.github.kthoms.operaton.connector.kafka.KafkaConnectorPlugin;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.context.SmartLifecycle;

/**
 * Starts the inbound consumers once the application context is complete (after the engine and the auto-deployment)
 * and stops them first on shutdown, before the engine goes away.
 *
 * <p>Holds no lock of its own: the plugin guards its state without holding a lock while consumers start or stop, so a
 * stop that arrives during a slow start reaches the plugin and ends that start (a lock here would make it wait).
 */
class KafkaInboundLifecycle implements SmartLifecycle {

    private final KafkaConnectorPlugin plugin;
    private final ProcessEngine processEngine;
    private volatile boolean running;

    KafkaInboundLifecycle(KafkaConnectorPlugin plugin, ProcessEngine processEngine) {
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

/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats.spring;

import io.github.kthoms.operaton.connector.nats.NatsConnectorPlugin;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.context.SmartLifecycle;

/**
 * Starts the inbound consumers once the application context is complete (after the engine and the auto-deployment)
 * and stops them first on shutdown, before the engine goes away.
 *
 * <p>No lock of its own: the plugin serialises start and stop and lets a stop end a start that is still running, so a
 * shutdown during a slow start is not held up behind it.
 */
class NatsInboundLifecycle implements SmartLifecycle {

    private final NatsConnectorPlugin plugin;
    private final ProcessEngine processEngine;
    private volatile boolean running;

    NatsInboundLifecycle(NatsConnectorPlugin plugin, ProcessEngine processEngine) {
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

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import java.util.Map;

/**
 * The shared-engine subclass of the README: a plugin with a no-argument constructor that builds its instances
 * itself, because {@code bpm-platform.xml} can only set text and primitive properties. Registered by class name
 * in {@code operaton-shared.cfg.xml} without any property.
 */
public class SharedEngineZendeskPlugin extends ZendeskConnectorPlugin {

    public SharedEngineZendeskPlugin() {
        setInstances(Map.of("shared", TestInstances.token()));
    }
}

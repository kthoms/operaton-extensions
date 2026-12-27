/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;

/**
 * Hooks the Bridge for Fluxnova extensions into a process engine. Register it in {@code operaton.cfg.xml} or the
 * engine configuration; in Spring Boot the starter {@code fluxnova-bridge-plugin-spring-boot-starter}
 * registers it. Replace with the extension's settings and its {@code preInit}, {@code postInit}
 * or {@code postProcessEngineBuild} hooks.
 */
public class FluxnovaBridgePlugin extends AbstractProcessEnginePlugin {}

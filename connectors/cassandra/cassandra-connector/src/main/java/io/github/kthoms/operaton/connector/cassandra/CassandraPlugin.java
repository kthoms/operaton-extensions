/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cassandra;

import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;

/**
 * Hooks the Apache Cassandra into a process engine. Register it in {@code operaton.cfg.xml} or the
 * engine configuration; in Spring Boot the starter {@code cassandra-connector-spring-boot-starter}
 * registers it. Replace with the extension's settings and its {@code preInit}, {@code postInit}
 * or {@code postProcessEngineBuild} hooks.
 */
public class CassandraPlugin extends AbstractProcessEnginePlugin {}

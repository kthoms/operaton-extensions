/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb.delegate;

import io.github.kthoms.operaton.connector.influxdb.InfluxdbOperation;
import io.github.kthoms.operaton.connector.influxdb.InfluxdbRegistry;
import java.util.List;

/**
 * Delegate of {@code influxdb-query}: runs a Flux query. See {@link AbstractInfluxdbDelegate} for how parameters and
 * results map to variables; the parameters and results are documented in the README.
 */
public class InfluxdbQueryDelegate extends AbstractInfluxdbDelegate {

    /** The parameters the delegate reads from the local variables. */
    static final List<String> PARAMETERS =
            List.of("connection", "query", "params", "maxRows", "truncate", RESULT_PREFIX);

    /** Finds the configuration through the engine that runs the task. */
    public InfluxdbQueryDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public InfluxdbQueryDelegate(InfluxdbRegistry registry) {
        super(InfluxdbOperation.QUERY, PARAMETERS, registry);
    }
}

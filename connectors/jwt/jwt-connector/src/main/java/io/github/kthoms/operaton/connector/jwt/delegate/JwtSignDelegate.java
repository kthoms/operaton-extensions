/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.delegate;

import io.github.kthoms.operaton.connector.jwt.JwtKeyRegistry;

/**
 * The {@code JavaDelegate} alternative to the connector {@code jwt-sign}: same parameters, results
 * as process variables {@code <resultPrefix><Name>} (see {@link AbstractJwtDelegate}).
 */
public class JwtSignDelegate extends AbstractJwtDelegate {

    /** Finds the keys through the engine that runs the task. */
    public JwtSignDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public JwtSignDelegate(JwtKeyRegistry registry) {
        super("sign", registry);
    }
}

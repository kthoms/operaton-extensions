/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

/** Builds the services of {@code operaton.cfg.xml} from the WireMock port that {@link AbstractEngineTest} publishes. */
public final class TestServices {

    private TestServices() {}

    public static ODataServiceConfig erp() {
        return Fixture.oauth(System.getProperty("odata.test.wiremock"));
    }

    /** The same fake with {@code string-variable-limit} raised to 4000 (databases other than Oracle). */
    public static ODataServiceConfig wide() {
        ODataServiceConfig config = erp();
        config.setStringVariableLimit(ODataServiceConfig.MAX_STRING_VARIABLE_LIMIT);
        return config;
    }
}

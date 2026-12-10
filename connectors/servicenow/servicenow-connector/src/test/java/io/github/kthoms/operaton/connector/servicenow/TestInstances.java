/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

/** Builds the instances of {@code operaton.cfg.xml} from the WireMock port that {@link AbstractEngineTest} publishes. */
public final class TestInstances {

    private TestInstances() {}

    public static ServiceNowInstanceConfig itsm() {
        return Fixture.clientCredentials(System.getProperty("servicenow.test.wiremock"));
    }

    /** The same fake with {@code string-variable-limit} raised to 4000 (databases other than Oracle). */
    public static ServiceNowInstanceConfig wide() {
        ServiceNowInstanceConfig config = itsm();
        config.setStringVariableLimit(ServiceNowInstanceConfig.MAX_STRING_VARIABLE_LIMIT);
        return config;
    }

    /** An instance with basic authentication, restricted to three ITSM tables. */
    public static ServiceNowInstanceConfig legacy() {
        ServiceNowInstanceConfig config = Fixture.basic(System.getProperty("servicenow.test.wiremock"));
        config.setAllowedTables(java.util.List.of("incident", "sc_request", "change_request"));
        return config;
    }
}

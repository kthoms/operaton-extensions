/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

/** Builds the org of {@code operaton.cfg.xml} from the WireMock port that {@link AbstractEngineTest} publishes. */
public final class TestOrgs {

    private TestOrgs() {}

    public static SalesforceOrgConfig crm() {
        return Fixture.clientCredentials(System.getProperty("salesforce.test.wiremock"));
    }

    /** The same fake with {@code string-variable-limit} raised to 4000 (databases other than Oracle). */
    public static SalesforceOrgConfig wide() {
        SalesforceOrgConfig config = crm();
        config.setStringVariableLimit(SalesforceOrgConfig.MAX_STRING_VARIABLE_LIMIT);
        return config;
    }
}

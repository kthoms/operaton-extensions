/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot;

/** Builds the accounts of {@code operaton.cfg.xml} from the WireMock port that {@link AbstractEngineTest} publishes. */
public final class TestAccounts {

    /** The token of the {@code wide} account: differs from the {@code crm} token to tell the accounts apart. */
    public static final String WIDE_TOKEN = "pat-eu1-9z8y7x6w-fake-test-token-0002";

    private TestAccounts() {}

    public static HubSpotAccountConfig crm() {
        return Fixture.account(System.getProperty("hubspot.test.wiremock"));
    }

    /** The same fake with {@code string-variable-limit} raised to 4000 (databases other than Oracle). */
    public static HubSpotAccountConfig wide() {
        HubSpotAccountConfig config = crm();
        config.setAccessToken(WIDE_TOKEN);
        config.setStringVariableLimit(HubSpotAccountConfig.MAX_STRING_VARIABLE_LIMIT);
        return config;
    }
}

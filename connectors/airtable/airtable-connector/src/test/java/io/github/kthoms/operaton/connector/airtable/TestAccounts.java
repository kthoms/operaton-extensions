/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

/** Builds the accounts of {@code operaton.cfg.xml} from the WireMock port that {@link AbstractEngineTest} publishes. */
public final class TestAccounts {

    /** The token of the {@code wide} account: differs from the {@code events} token to tell the accounts apart. */
    public static final String WIDE_TOKEN = "patFAKE0000000002.fake-test-token-0002";

    private TestAccounts() {}

    public static AirtableAccountConfig events() {
        return Fixture.account(System.getProperty("airtable.test.wiremock"));
    }

    /** The same fake with {@code string-variable-limit} raised to 4000 (databases other than Oracle). */
    public static AirtableAccountConfig wide() {
        AirtableAccountConfig config = events();
        config.setAccessToken(WIDE_TOKEN);
        config.setStringVariableLimit(AirtableAccountConfig.MAX_STRING_VARIABLE_LIMIT);
        return config;
    }
}

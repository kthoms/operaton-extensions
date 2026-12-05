/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

/** Builds the account of {@code operaton.cfg.xml} from the WireMock port that {@link AbstractEngineTest} publishes. */
public final class TestAccounts {

    private TestAccounts() {}

    public static GoogleAccountConfig main() {
        return Fixture.account(System.getProperty("google.test.wiremock"));
    }
}

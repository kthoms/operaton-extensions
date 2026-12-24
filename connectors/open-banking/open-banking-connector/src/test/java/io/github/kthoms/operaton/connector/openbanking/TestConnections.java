/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

/** The connections of the engine tests (see operaton.cfg.xml): both providers play against {@link Stubs}. */
public final class TestConnections {

    private TestConnections() {}

    /** The GoCardless connection {@code gc}, pointing at WireMock. */
    public static OpenBankingConfig gocardless() {
        return Stubs.gocardless();
    }

    /** The Tink connection {@code tink}, pointing at WireMock. */
    public static OpenBankingConfig tink() {
        return Stubs.tink();
    }
}

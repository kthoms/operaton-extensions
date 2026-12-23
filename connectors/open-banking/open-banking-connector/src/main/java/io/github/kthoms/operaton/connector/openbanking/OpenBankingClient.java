/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import io.github.kthoms.operaton.connector.openbanking.internal.BankingApi;
import io.github.kthoms.operaton.connector.openbanking.internal.GoCardlessApi;
import io.github.kthoms.operaton.connector.openbanking.internal.Http;
import io.github.kthoms.operaton.connector.openbanking.internal.Sleeper;
import io.github.kthoms.operaton.connector.openbanking.internal.TinkApi;
import java.net.URI;
import java.time.Clock;

/**
 * One configured connection: the validated settings, the transport and the provider's API with its token cache.
 * Obtained from {@link OpenBankingRegistry#connection(String)}; operations run through the connectors and
 * delegates. Thread-safe: everything it holds is immutable or guarded.
 */
public final class OpenBankingClient {

    private final String name;
    private final OpenBankingConfig config;
    private final Http http;
    private final BankingApi api;
    private final Clock clock;

    OpenBankingClient(String name, OpenBankingConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.clock = clock;
        this.http = new Http(name, config, sleeper);
        URI base = config.baseUri("Open Banking connection '" + name + "': ");
        this.api = config.getProvider() == OpenBankingConfig.Provider.TINK
                ? new TinkApi(config, base)
                : new GoCardlessApi(config, base);
    }

    /** The configured name of the connection. */
    public String name() {
        return name;
    }

    /** The validated settings of the connection; they hold secrets, so never log them as text. */
    public OpenBankingConfig config() {
        return config;
    }

    /** The transport. Not API. */
    public Http http() {
        return http;
    }

    /** The provider's operations. Not API. */
    public BankingApi api() {
        return api;
    }

    /** The time source. Not API. */
    public Clock clock() {
        return clock;
    }
}

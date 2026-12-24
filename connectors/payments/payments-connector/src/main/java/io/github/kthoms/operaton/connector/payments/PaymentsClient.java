/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import io.github.kthoms.operaton.connector.payments.internal.AdyenApi;
import io.github.kthoms.operaton.connector.payments.internal.Http;
import io.github.kthoms.operaton.connector.payments.internal.MollieApi;
import io.github.kthoms.operaton.connector.payments.internal.PayPalApi;
import io.github.kthoms.operaton.connector.payments.internal.PaymentApi;
import io.github.kthoms.operaton.connector.payments.internal.Sleeper;
import java.net.URI;
import java.time.Clock;

/**
 * One configured connection: the validated settings, the transport and the provider's API with its token cache.
 * Obtained from {@link PaymentsRegistry#connection(String)}; operations run through the connectors and delegates.
 * Thread-safe: everything it holds is immutable or guarded.
 */
public final class PaymentsClient {

    private final String name;
    /** A private snapshot: no caller gets this object, so no one can change a validated setting afterwards. */
    private final PaymentsConfig config;

    private final Http http;
    private final PaymentApi api;
    private final Clock clock;

    PaymentsClient(String name, PaymentsConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.clock = clock;
        this.http = new Http(name, config, sleeper);
        URI base = config.baseUri("Payments connection '" + name + "': ");
        this.api = switch (config.getProvider()) {
            case ADYEN -> new AdyenApi(config, base);
            case MOLLIE -> new MollieApi(config, base);
            case PAYPAL -> new PayPalApi(config, base, clock);
        };
    }

    /** The configured name of the connection. */
    public String name() {
        return name;
    }

    /**
     * A copy of the validated settings of the connection (changing the copy changes nothing); they hold secrets, so
     * never log them as text.
     */
    public PaymentsConfig config() {
        return config.copy();
    }

    /** The transport. Not API. */
    public Http http() {
        return http;
    }

    /** The provider's operations. Not API. */
    public PaymentApi api() {
        return api;
    }

    /** The time source. Not API. */
    public Clock clock() {
        return clock;
    }
}

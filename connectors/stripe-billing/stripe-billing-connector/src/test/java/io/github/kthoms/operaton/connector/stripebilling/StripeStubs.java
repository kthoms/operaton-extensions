/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * The two stand-ins for Stripe that the tests share, started once per JVM before any engine is built:
 * WireMock for what a real Stripe does only on bad days (declines, throttling, server errors, stalled answers,
 * idempotent replays), and stripe-mock, Stripe's own server generated from its OpenAPI spec, which rejects a
 * request whose parameters do not match the real API.
 */
final class StripeStubs {

    static final String STRIPE_MOCK_IMAGE = "stripe/stripe-mock:v0.207.0";
    static final WireMockServer WIREMOCK;
    static final GenericContainer<?> STRIPE_MOCK;

    static {
        WIREMOCK = new WireMockServer(wireMockConfig().dynamicPort());
        WIREMOCK.start();
        STRIPE_MOCK = new GenericContainer<>(STRIPE_MOCK_IMAGE)
                .withExposedPorts(12111)
                .waitingFor(Wait.forListeningPort());
        STRIPE_MOCK.start();
        System.setProperty("stripe.test.wiremock", "http://localhost:" + WIREMOCK.port());
        System.setProperty(
                "stripe.test.stripemock", "http://" + STRIPE_MOCK.getHost() + ":" + STRIPE_MOCK.getMappedPort(12111));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            WIREMOCK.stop();
            STRIPE_MOCK.stop();
        }));
    }

    private StripeStubs() {}

    static String wiremockUrl() {
        return "http://localhost:" + WIREMOCK.port();
    }

    static String stripeMockUrl() {
        return "http://" + STRIPE_MOCK.getHost() + ":" + STRIPE_MOCK.getMappedPort(12111);
    }
}

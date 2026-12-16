/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * One in-JVM WireMock server per test class that stands in for Zendesk (under {@code /api/v2}, and under {@code
 * /proxy/api/v2} for the instance whose base URL has a path prefix). The JUnit lifecycle starts it before the
 * class (and before the engine of the engine tests, hence {@code @Order(1)}) and stops it after the class; its
 * port is published as the system property {@code zendesk.test.wiremock} for {@code operaton.cfg.xml}.
 */
abstract class WireMockSupport {

    /** The server of the running test class; set before the class's tests and engines start. */
    static WireMockServer WIREMOCK;

    @RegisterExtension
    @Order(1)
    static final Lifecycle LIFECYCLE = new Lifecycle();

    @BeforeEach
    void resetWireMock() {
        WIREMOCK.resetAll();
    }

    /** Starts the server before all tests of a class and stops it afterwards. */
    static final class Lifecycle implements BeforeAllCallback, AfterAllCallback {

        @Override
        public void beforeAll(ExtensionContext context) {
            WIREMOCK = new WireMockServer(wireMockConfig().dynamicPort());
            WIREMOCK.start();
            System.setProperty("zendesk.test.wiremock", "http://localhost:" + WIREMOCK.port());
        }

        @Override
        public void afterAll(ExtensionContext context) {
            WIREMOCK.stop();
        }
    }
}

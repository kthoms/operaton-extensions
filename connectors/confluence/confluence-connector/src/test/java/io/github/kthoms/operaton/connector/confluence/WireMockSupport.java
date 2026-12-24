/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.BeforeEach;

/**
 * One in-JVM WireMock server that stands in for Confluence Cloud (under {@code /rest/api/3}) and for a
 * Data Center with the context path {@code /confluence} (under {@code /confluence/rest/api/2}). The port is
 * published as the system property {@code confluence.test.wiremock} for {@code operaton.cfg.xml}.
 */
abstract class WireMockSupport {

    static final WireMockServer WIREMOCK;

    static {
        WIREMOCK = new WireMockServer(wireMockConfig().dynamicPort());
        WIREMOCK.start();
        System.setProperty("confluence.test.wiremock", "http://localhost:" + WIREMOCK.port());
        Runtime.getRuntime().addShutdownHook(new Thread(WIREMOCK::stop));
    }

    @BeforeEach
    void resetWireMock() {
        WIREMOCK.resetAll();
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.example;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;

/** Shared test fixtures: the WireMock server start, loading the mappings of the example's {@code wiremock/} folder. */
final class TestSupport {

    private TestSupport() {}

    /**
     * A started WireMock server (the example's own mappings, {@code wiremock/mappings}, response templating on, the
     * same as the compose file's image) on a free port, bound to the IPv4 loopback address only. A server bound to the wildcard
     * address can be handed a port on which another process on the machine (a container's forwarded port, another
     * build's server) already listens on 127.0.0.1 or ::1: the OS allows both, a connection to localhost then reaches
     * the other listener and the test sees its 404. Bound to 127.0.0.1 itself, a taken port fails the start loudly, and
     * the next free port is tried.
     */
    static WireMockServer startServer() {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 5; attempt++) {
            WireMockServer server = new WireMockServer(WireMockConfiguration.options()
                    .dynamicPort()
                    .bindAddress("127.0.0.1")
                    .usingFilesUnderDirectory("wiremock")
                    .globalTemplating(true));
            try {
                server.start();
                return server;
            } catch (RuntimeException e) {
                last = e;
            }
        }
        throw new IllegalStateException("could not start a WireMock server on 127.0.0.1 in 5 attempts", last);
    }
}

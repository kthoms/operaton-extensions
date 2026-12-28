/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * startServer() copied from connectors/docusign (TestSupport.java) of this repository.
 */
package io.github.kthoms.operaton.connector.n8n;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Shared test fixtures: the one way every n8n test starts a WireMock server. */
final class TestSupport {

    private TestSupport() {}

    /**
     * A started WireMock server on a free port, bound to the IPv4 loopback address only. A server bound to the wildcard
     * address can be handed a port on which another process on the machine (a container's forwarded port, another
     * build's server) already listens on 127.0.0.1 or ::1: the OS allows both, a connection to localhost then reaches
     * the other listener and the test sees its 404. Bound to 127.0.0.1 itself, a taken port fails the start loudly, and
     * the next free port is tried.
     */
    static WireMockServer startServer() {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 5; attempt++) {
            WireMockServer server = new WireMockServer(
                    WireMockConfiguration.options().dynamicPort().bindAddress("127.0.0.1"));
            try {
                server.start();
                return server;
            } catch (RuntimeException e) {
                last = e;
            }
        }
        throw new IllegalStateException("could not start a WireMock server on 127.0.0.1 in 5 attempts", last);
    }

    /** The base URL of a server started by {@link #startServer()}. */
    static String baseUrl(WireMockServer server) {
        return "http://127.0.0.1:" + server.port();
    }

    /** Lower-case hex SHA-256 of the UTF-8 bytes of {@code text}: the expected value of a hashed key. */
    static String sha256Hex(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required of every Java platform", e);
        }
    }
}

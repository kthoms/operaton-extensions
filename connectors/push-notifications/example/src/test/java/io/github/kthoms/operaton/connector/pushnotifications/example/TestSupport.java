/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.example;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Shared test fixtures: the WireMock server start. The server loads the mappings of {@code example/wiremock/mappings},
 * the same files {@code compose.yaml} mounts into the WireMock container of the offline demo.
 */
final class TestSupport {

    private TestSupport() {}

    /**
     * The {@code wiremock} folder of the example, resolved from the module's base directory (the {@code basedir}
     * property Maven sets for the test JVM, else the working directory), also when the tests run from the extension's
     * root.
     */
    static Path wiremockDirectory() {
        Path base = Path.of(System.getProperty("basedir", System.getProperty("user.dir")));
        for (Path candidate :
                List.of(base.resolve("wiremock"), base.resolve("example").resolve("wiremock"))) {
            if (Files.isDirectory(candidate.resolve("mappings"))) {
                return candidate;
            }
        }
        throw new IllegalStateException("The WireMock mappings of the example were not found below " + base
                + ": expected wiremock/mappings in the example module");
    }

    /**
     * A started WireMock server on a free port, bound to the IPv4 loopback address only, with the mappings of the
     * example. A server bound to the wildcard address can be handed a port on which another process on the machine (a
     * container's forwarded port, another build's server) already listens on 127.0.0.1 or ::1: the OS allows both, a
     * connection to localhost then reaches the other listener and the test sees its 404. Bound to 127.0.0.1 itself, a
     * taken port fails the start loudly, and the next free port is tried. A server whose start failed is stopped.
     */
    static WireMockServer startServer() {
        Path directory = wiremockDirectory();
        RuntimeException failure = null;
        for (int attempt = 1; attempt <= 5; attempt++) {
            WireMockServer server = new WireMockServer(WireMockConfiguration.options()
                    .dynamicPort()
                    .bindAddress("127.0.0.1")
                    .usingFilesUnderDirectory(directory.toString()));
            try {
                server.start();
                return server;
            } catch (RuntimeException e) {
                try {
                    server.stop();
                } catch (RuntimeException stopFailure) {
                    e.addSuppressed(stopFailure);
                }
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        throw new IllegalStateException("could not start a WireMock server on 127.0.0.1 in 5 attempts", failure);
    }
}

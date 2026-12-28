/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.finos.fluxnova.bpm.test.rules.MockConnectorRule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The released {@code fluxnova-bpm-testing:2.0.0} itself, exercised through its own real API ({@code
 * MockConnectorRule}, a real {@code WireMockServer} with the artifact's own {@code ConnectorResponseTransformer}): a
 * sibling of {@code RegressionAggregateTest} (which only proves classes of {@code fluxnova-bpm-testing}, {@code
 * -mockito} and {@code -process-coverage} load without a classpath conflict), {@code MockitoVerificationTest} (the
 * {@code -mockito} artifact) and {@code ProcessCoverageVerificationTest} (the {@code -process-coverage} artifact) —
 * each artifact of the testing family now has a test that exercises its own distinct real API, not only a loaded
 * class.
 *
 * <p>{@code fluxnova-bpm-assert} (the artifact {@code VariableHelpers}/{@code FlowHelpers} actually resolve a
 * variable or advance a job through, via {@code ProcessEngineTests}) is deliberately NOT a dependency here: its
 * {@code org.finos.fluxnova.bpm.engine.test.assertions} package falls under a package this bridge's own
 * {@code fluxnova-bridge-plugin-test} module partially owns ({@code org.finos.fluxnova.bpm.engine.test.*}), so
 * adding it trips {@code NoForeignPackageClashTest} (confirmed by trying it: the real jar's classes conflict).
 * {@code MockConnectorRule} avoids that: its package ({@code org.finos.fluxnova.bpm.test.rules}) and its only real
 * dependency ({@code org.wiremock:wiremock-standalone}, already a compile-scope, non-excluded transitive dependency
 * of {@code fluxnova-bpm-testing} itself) are both outside the bridge's own package space.
 */
class FluxnovaBpmTestingVerificationTest {

    private MockConnectorRule server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop();
        }
    }

    @Test
    void connectorResponseTransformerReplacesTheConnectionHeaderOnARealStubbedCall() throws Exception {
        int port = freePort();
        server = new MockConnectorRule(port);
        server.start();
        server.stubFor(get(urlEqualTo("/hello"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/plain")
                        // a real upstream response can send its own Connection header; the transformer must
                        // replace it, not merely add to it
                        .withHeader("Connection", "keep-alive")
                        .withBody("hi fluxnova")));

        RawHttpResponse response = rawGet(port, "/hello");

        assertThat(response.statusCode).isEqualTo(200);
        assertThat(response.body).isEqualTo("hi fluxnova");
        // ConnectorResponseTransformer.updateHeaders: every existing "Connection" header is dropped and replaced
        // with exactly one "Connection: close" (applyGlobally() == true: every stubbed response goes through it);
        // read over a raw socket, not java.net.http.HttpClient, which silently strips this restricted header
        assertThat(response.headerValues("Connection")).containsExactly("close");
    }

    @Test
    void theConnectionHeaderIsAddedEvenWhenTheStubbedResponseNeverHadOne() throws Exception {
        int port = freePort();
        server = new MockConnectorRule(port);
        server.start();
        // no Connection header on the stub at all: updateHeaders must still add one, not merely replace an existing
        server.stubFor(get(urlEqualTo("/no-connection-header"))
                .willReturn(aResponse().withStatus(200).withBody("no header to begin with")));

        RawHttpResponse response = rawGet(port, "/no-connection-header");

        assertThat(response.statusCode).isEqualTo(200);
        assertThat(response.body).isEqualTo("no header to begin with");
        assertThat(response.headerValues("Connection")).containsExactly("close");
    }

    /** A TCP port free at the moment of the call (briefly bound then released): {@code MockConnectorRule}'s
     * constructor takes a concrete port, not {@code dynamicPort()}. */
    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    /**
     * A plain HTTP/1.1 GET over a raw socket: {@code java.net.http.HttpClient} (and {@code HttpURLConnection})
     * silently drop the restricted {@code Connection} response header before user code ever sees it, which would
     * hide exactly the behaviour under test. The request itself does not send {@code Connection: close} (that would
     * make the underlying HTTP server echo its own extra {@code Connection: close}, on top of the one {@code
     * ConnectorResponseTransformer} adds, and double-count it); WireMock's response here never declares a
     * {@code Content-Length} (the transformer's {@code Response.Builder.like(...).but()} rebuild loses it), so the
     * body is read to end-of-stream instead, which {@code ConnectorResponseTransformer}'s own
     * {@code Connection: close} on every response (it {@code applyGlobally()}s) guarantees terminates.
     */
    private static RawHttpResponse rawGet(int port, String path) throws IOException {
        try (Socket socket = new Socket("localhost", port)) {
            socket.getOutputStream()
                    .write(("GET " + path + " HTTP/1.1\r\n" + "Host: localhost:" + port + "\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
            BufferedReader in =
                    new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            String statusLine = in.readLine();
            int statusCode = Integer.parseInt(statusLine.split(" ")[1]);
            List<String> headers = new ArrayList<>();
            String line;
            while ((line = in.readLine()) != null && !line.isEmpty()) {
                headers.add(line);
            }
            StringBuilder body = new StringBuilder();
            while ((line = in.readLine()) != null) {
                body.append(line);
            }
            return new RawHttpResponse(statusCode, headers, body.toString());
        }
    }

    private record RawHttpResponse(int statusCode, List<String> headers, String body) {
        List<String> headerValues(String name) {
            return headers.stream()
                    .filter(header -> header.regionMatches(true, 0, name + ":", 0, name.length() + 1))
                    .map(header -> header.substring(header.indexOf(':') + 1).strip())
                    .toList();
        }
    }
}

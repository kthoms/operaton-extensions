/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.binaryEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;
import io.github.kthoms.operaton.connector.msgraph.internal.Limits;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A very large limit must still pass the real bytes: no int overflow in the capped reads. */
class GraphHugeLimitTest {

    @BeforeEach
    void setUp() {
        GraphStub.reset();
    }

    @Test
    void downloadWithMaxSizeLongMaxValueReturnsTheRealContent() {
        GraphStub.SERVER.stubFor(
                get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/items/i1"))
                        .willReturn(
                                aResponse()
                                        .withBody(
                                                "{\"id\":\"i1\",\"name\":\"a.pdf\",\"size\":13,\"file\":{\"mimeType\":\"application/pdf\"}}")));
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/items/i1/content"))
                .willReturn(aResponse().withStatus(302).withHeader("Location", GraphStub.url() + "/files/x")));
        GraphStub.SERVER.stubFor(
                get(urlEqualTo("/files/x")).willReturn(aResponse().withBody("%PDF-signed!!")));
        GraphAccountRegistry registry = new GraphAccountRegistry(Map.of("app", GraphStub.app()), "app");

        Map<String, Object> params = new HashMap<>();
        params.put("itemId", "i1");
        params.put("maxSize", Long.MAX_VALUE);
        GraphDownload download = (GraphDownload)
                GraphAction.DRIVE_DOWNLOAD.execute(registry, params).get("download");

        assertThat(download.getText()).isEqualTo("%PDF-signed!!");
    }

    @Test
    void uploadWithTheLargestSupportedLimitSendsTheRealContent() {
        GraphStub.SERVER.stubFor(put(urlPathEqualTo("/v1.0/drives/b!defaultDrive/root:/a.txt:/content"))
                .willReturn(aResponse().withStatus(201).withBody("{\"id\":\"i1\",\"name\":\"a.txt\",\"size\":5}")));
        GraphAccountConfig config = GraphStub.app();
        config.setMaxUploadBytes(Limits.MAX_BYTES);
        GraphAccountRegistry registry = new GraphAccountRegistry(Map.of("app", config), "app");

        Map<String, Object> params = new HashMap<>();
        params.put("path", "a.txt");
        params.put("content", new java.io.ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)));
        GraphAction.DRIVE_UPLOAD.execute(registry, params);

        GraphStub.SERVER.verify(putRequestedFor(urlPathEqualTo("/v1.0/drives/b!defaultDrive/root:/a.txt:/content"))
                .withRequestBody(binaryEqualTo("hello".getBytes(StandardCharsets.UTF_8))));
    }

    /**
     * A limit that cannot be honoured is refused at startup (before this fix {@code Long.MAX_VALUE} wrapped
     * to a zero-byte read: an empty file was uploaded with {@code replace}).
     */
    @Test
    void uploadLimitOfLongMaxValueIsRefusedAtStartup() {
        GraphAccountConfig config = GraphStub.app();
        config.setMaxUploadBytes(Long.MAX_VALUE);
        assertThatThrownBy(() -> new GraphAccountRegistry(Map.of("app", config), "app"))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("max-upload-bytes must be between 1 and " + Limits.MAX_BYTES);
    }

    @Test
    void maxSizeOfTheProcessCanOnlyLowerTheAccountLimit() {
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/items/i1"))
                .willReturn(aResponse().withBody("{\"id\":\"i1\",\"name\":\"a\",\"size\":1,\"file\":{}}")));
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/items/i1/content"))
                .willReturn(aResponse().withBody("0123456789")));
        GraphAccountConfig config = GraphStub.app();
        config.setMaxDownloadBytes(5);
        GraphAccountRegistry registry = new GraphAccountRegistry(Map.of("app", config), "app");
        for (Object maxSize : new Object[] {6L, 1000L, Integer.MAX_VALUE, Long.MAX_VALUE}) {
            Map<String, Object> params = new HashMap<>();
            params.put("itemId", "i1");
            params.put("maxSize", maxSize);
            assertThatThrownBy(() -> GraphAction.DRIVE_DOWNLOAD.execute(registry, params))
                    .as("maxSize %s", maxSize)
                    .hasMessageContaining("larger than the allowed 5 bytes");
        }
    }

    /** The one capped read at the limits that matter: below, at and above the edge, and the unsupported ones. */
    @Test
    void cappedReadAtTheEdges() throws Exception {
        long limit = 8;
        assertThat(Limits.readCapped(new java.io.ByteArrayInputStream(new byte[7]), limit))
                .hasSize(7);
        assertThat(Limits.readCapped(new java.io.ByteArrayInputStream(new byte[8]), limit))
                .hasSize(8);
        // one byte above the limit is returned as limit + 1 so that the caller can refuse it
        assertThat(Limits.readCapped(new java.io.ByteArrayInputStream(new byte[9]), limit))
                .hasSize(9);
        assertThat(Limits.readCapped(new java.io.ByteArrayInputStream(new byte[100]), limit))
                .hasSize(9);
        assertThat(Limits.readCapped(
                        new java.io.ByteArrayInputStream("hi".getBytes(StandardCharsets.UTF_8)), Limits.MAX_BYTES))
                .hasSize(2);
        for (long unsupported :
                new long[] {Long.MAX_VALUE, Long.MAX_VALUE - 1, Integer.MAX_VALUE, Limits.MAX_BYTES + 1, 0, -1}) {
            assertThatThrownBy(() -> Limits.readCapped(new java.io.ByteArrayInputStream(new byte[1]), unsupported))
                    .as("limit %s", unsupported)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void everyLimitOfTheConfigurationHasTheSameUpperBound() {
        java.util.Map<String, java.util.function.BiConsumer<GraphAccountConfig, Long>> setters = java.util.Map.of(
                "max-download-bytes", GraphAccountConfig::setMaxDownloadBytes,
                "max-upload-bytes", GraphAccountConfig::setMaxUploadBytes,
                "max-attachment-bytes", GraphAccountConfig::setMaxAttachmentBytes);
        setters.forEach((name, setter) -> {
            for (long bad : new long[] {Long.MAX_VALUE, Integer.MAX_VALUE, Limits.MAX_BYTES + 1, 0, -1}) {
                GraphAccountConfig config = GraphStub.app();
                setter.accept(config, bad);
                assertThatThrownBy(() -> new GraphAccountRegistry(Map.of("app", config), "app"))
                        .as("%s = %s", name, bad)
                        .hasMessageContaining(name + " must be between 1 and " + Limits.MAX_BYTES);
            }
            GraphAccountConfig ok = GraphStub.app();
            setter.accept(ok, Limits.MAX_BYTES);
            new GraphAccountRegistry(Map.of("app", ok), "app");
        });
    }
}

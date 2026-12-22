/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import io.github.kthoms.operaton.client.javarest.model.DeploymentWithDefinitionsDto;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

/** What the integration tests deploy. */
final class Fixture {

    static final String PROCESS_KEY = "it-flow";
    static final String BPMN_RESOURCE = "it-flow.bpmn";
    static final String DIAGRAM_RESOURCE = "it-flow.it-flow.png";

    /** A diagram of the model: the PNG signature and then every byte value twice, so that no byte can be lost unseen. */
    static final byte[] DIAGRAM = diagram();

    private Fixture() {}

    static String bpmn() {
        try (InputStream in = Fixture.class.getResourceAsStream("/it/it-flow.bpmn")) {
            if (in == null) {
                throw new IllegalStateException("/it/it-flow.bpmn is missing from the test resources");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read /it/it-flow.bpmn", e);
        }
    }

    private static byte[] diagram() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'});
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < 256; i++) {
                out.write(i);
            }
        }
        return out.toByteArray();
    }

    /**
     * Deploys the model and its diagram in one call. The generated operation sends one file per call (the OpenAPI document has one
     * {@code data} part), and the engine only attaches a diagram to a model that is deployed together with it, so this builds the
     * request with {@link MultipartFormData} and sends it with {@code java.net.http}.
     */
    static DeploymentWithDefinitionsDto deployFlowWithDiagram(ApiClient apiClient, String deploymentName)
            throws Exception {
        MultipartFormData form = new MultipartFormData()
                .addText("deployment-name", deploymentName)
                .addFile("data", BinaryContent.of(BPMN_RESOURCE, bpmn().getBytes(StandardCharsets.UTF_8)))
                .addFile("diagram", BinaryContent.of(DIAGRAM_RESOURCE, "image/png", DIAGRAM));
        HttpRequest request = HttpRequest.newBuilder(URI.create(apiClient.getBaseUri() + "/deployment/create"))
                .header("Content-Type", form.contentType())
                .header("Accept", "application/json")
                .POST(form.publisher())
                .build();
        HttpResponse<byte[]> response =
                HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("deployment failed: " + response.statusCode() + " "
                    + new String(response.body(), StandardCharsets.UTF_8));
        }
        return apiClient.getObjectMapper().readValue(response.body(), DeploymentWithDefinitionsDto.class);
    }
}

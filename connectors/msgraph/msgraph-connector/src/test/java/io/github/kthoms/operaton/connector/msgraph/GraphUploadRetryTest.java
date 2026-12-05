/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * An upload is repeated after an unknown outcome (502, 503, 504) only when it overwrites
 * ({@code conflictBehavior=replace}); with {@code fail} a repeat would answer 409 for a file that was
 * stored, with {@code rename} it would create a second file. 429 (throttled, "the requests fail" per
 * https://learn.microsoft.com/en-us/graph/throttling) is repeated in every mode.
 */
class GraphUploadRetryTest {

    private static final String CONTENT = "/v1.0/drives/b!defaultDrive/root:/a.txt:/content";
    private GraphAccountRegistry registry;

    @BeforeEach
    void setUp() {
        GraphStub.reset();
        GraphAccountConfig config = GraphStub.app();
        registry = new GraphAccountRegistry(Map.of("app", config), "app", d -> {}, java.time.Clock.systemUTC());
    }

    private void stubFirstThenCreated(int firstStatus) {
        GraphStub.SERVER.stubFor(put(urlPathEqualTo(CONTENT))
                .inScenario("upload")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(firstStatus).withHeader("Retry-After", "1"))
                .willSetStateTo("second"));
        GraphStub.SERVER.stubFor(put(urlPathEqualTo(CONTENT))
                .inScenario("upload")
                .whenScenarioStateIs("second")
                .willReturn(aResponse().withStatus(201).withBody("{\"id\":\"i1\",\"name\":\"a.txt\"}")));
    }

    private Map<String, Object> upload(String conflictBehavior) {
        Map<String, Object> params = new HashMap<>();
        params.put("path", "a.txt");
        params.put("content", "hello");
        if (conflictBehavior != null) {
            params.put("conflictBehavior", conflictBehavior);
        }
        return GraphAction.DRIVE_UPLOAD.execute(registry, params);
    }

    @Test
    void replaceIsRepeatedAfter502_503_504() {
        for (int status : new int[] {502, 503, 504}) {
            GraphStub.reset();
            stubFirstThenCreated(status);
            assertThat(upload(null)).containsEntry("itemId", "i1");
            GraphStub.SERVER.verify(2, putRequestedFor(urlPathEqualTo(CONTENT)));
        }
    }

    @Test
    void failAndRenameAreNotRepeatedAfter502_503_504() {
        for (String mode : new String[] {"fail", "rename"}) {
            for (int status : new int[] {502, 503, 504}) {
                GraphStub.reset();
                stubFirstThenCreated(status);
                assertThatThrownBy(() -> upload(mode))
                        .as("%s after %s", mode, status)
                        .isInstanceOfSatisfying(
                                GraphApiException.class,
                                e -> assertThat(e.getHttpStatus()).isEqualTo(status));
                GraphStub.SERVER.verify(1, putRequestedFor(urlPathEqualTo(CONTENT)));
            }
        }
    }

    @Test
    void throttlingIsRepeatedInEveryMode() {
        for (String mode : new String[] {"fail", "rename", "replace"}) {
            GraphStub.reset();
            stubFirstThenCreated(429);
            assertThat(upload(mode)).containsEntry("itemId", "i1");
            GraphStub.SERVER.verify(2, putRequestedFor(urlPathEqualTo(CONTENT)));
        }
    }
}

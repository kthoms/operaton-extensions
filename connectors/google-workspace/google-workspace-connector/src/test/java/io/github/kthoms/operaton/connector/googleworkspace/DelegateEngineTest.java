/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The delegate, run from BPMN in the embedded engine, honours the documented common parameters
 * ({@code bpmnErrors}) and is lenient about extra local variables, yet never takes a
 * credential-looking variable into the request.
 */
class DelegateEngineTest extends AbstractEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy("gw-delegate-error");
    }

    private static void stubSheet(int status, String body) {
        WIREMOCK.stubFor(get(urlPathEqualTo("/v4/spreadsheets/S1/values/A1"))
                .willReturn(aResponse().withStatus(status).withBody(body)));
    }

    @Test
    void theDelegateRaisesTheBpmnErrorWhenAskedFor() {
        stubSheet(404, "{\"error\":{\"code\":404,\"message\":\"gone\",\"status\":\"NOT_FOUND\"}}");

        ProcessInstance caught = start("gw-delegate-error", Map.of("sheetId", "S1", "raise", true));

        assertThat(endedActivities(caught)).contains("notFound", "endNotFound").doesNotContain("end");
    }

    @Test
    void theDelegateFailsTheTaskWithoutBpmnErrors() {
        stubSheet(404, "{\"error\":{\"code\":404,\"message\":\"gone\",\"status\":\"NOT_FOUND\"}}");

        assertThatThrownBy(() -> start("gw-delegate-error", Map.of("sheetId", "S1", "raise", false)))
                .hasStackTraceContaining("HTTP 404 (NOT_FOUND)");
    }

    @Test
    void extraAndCredentialLookingLocalsDoNotFailTheDelegateAndNeverReachGoogle() {
        stubSheet(200, "{\"range\":\"Sheet1!A1\",\"values\":[[\"x\"]]}");

        ProcessInstance instance = start("gw-delegate-error", Map.of("sheetId", "S1", "raise", false));

        assertThat(historic(instance, "googleOk")).isEqualTo(true);
        var request = WIREMOCK.findAll(getRequestedFor(urlPathEqualTo("/v4/spreadsheets/S1/values/A1")))
                .get(0);
        assertThat(request.getUrl()).doesNotContain("SECRET-FROM-VARIABLE");
        assertThat(request.getHeaders().toString()).doesNotContain("SECRET-FROM-VARIABLE");
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer " + Fixture.ACCESS_TOKEN);
    }
}

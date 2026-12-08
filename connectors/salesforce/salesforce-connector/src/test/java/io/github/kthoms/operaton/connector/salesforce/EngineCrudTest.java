/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.DATA;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * create, update and delete from BPMN on the embedded engine against WireMock: the request that
 * reaches Salesforce (method, path, headers, body) and the variables the output mapping sets.
 */
class EngineCrudTest extends AbstractEngineTest {

    private static final String TASK = "00T5g00000AbCdEEAV";

    @BeforeEach
    void deployProcesses() {
        deploy("sf-crud");
    }

    @Test
    void createPostsTheMappedRecordAndSetsIdAndStatus() {
        WIREMOCK.stubFor(post(urlEqualTo(DATA + "/sobjects/Task/"))
                .willReturn(json(201, "{\"id\":\"" + TASK + "\",\"success\":true,\"errors\":[]}")));

        ProcessInstance instance = start("sf-create", Map.of("subject", "Call Ada"));

        assertThat(historic(instance, "taskId")).isEqualTo(TASK);
        assertThat(historic(instance, "taskStatus")).isEqualTo(201);
        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo(DATA + "/sobjects/Task/"))
                        .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN))
                        .withHeader("Content-Type", equalTo("application/json; charset=UTF-8"))
                        .withRequestBody(equalToJson("{\"Subject\":\"Call Ada\",\"Priority\":\"High\"}", true, false)));
    }

    @Test
    void updatePatchesTheRecordAndSetsIdAndStatus() {
        WIREMOCK.stubFor(patch(urlEqualTo(DATA + "/sobjects/Task/" + TASK)).willReturn(noContent()));

        ProcessInstance instance = start("sf-update", Map.of("taskId", TASK, "newStatus", "Completed"));

        assertThat(historic(instance, "updatedId")).isEqualTo(TASK);
        assertThat(historic(instance, "updateStatus")).isEqualTo(204);
        WIREMOCK.verify(
                1,
                patchRequestedFor(urlEqualTo(DATA + "/sobjects/Task/" + TASK))
                        .withRequestBody(equalToJson("{\"Status\":\"Completed\"}", true, false)));
    }

    @Test
    void deleteRemovesTheRecordAndSetsIdAndStatus() {
        WIREMOCK.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/" + TASK)).willReturn(noContent()));

        ProcessInstance instance = start("sf-delete", Map.of("taskId", TASK));

        assertThat(historic(instance, "deletedId")).isEqualTo(TASK);
        assertThat(historic(instance, "deleteStatus")).isEqualTo(204);
        WIREMOCK.verify(
                1,
                deleteRequestedFor(urlEqualTo(DATA + "/sobjects/Task/" + TASK))
                        .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN)));
    }

    @Test
    void deleteOfADeletedRecordFailsTheTaskWithTheCodeAndLeavesNoInstance() {
        WIREMOCK.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/" + TASK))
                .willReturn(json(
                        404,
                        "[{\"message\":\"entity is deleted\",\"errorCode\":\"ENTITY_IS_DELETED\",\"fields\":[]}]")));

        assertThatThrownBy(() -> start("sf-delete", Map.of("taskId", TASK)))
                .hasStackTraceContaining("HTTP 404 (ENTITY_IS_DELETED)");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void anUpsertMatchingSeveralRecordsIsCaughtAsMultipleChoices() {
        WIREMOCK.stubFor(patch(urlEqualTo(DATA + "/sobjects/Lead/Web_Form_Id__c/F-9"))
                .willReturn(json(300, "[\"" + DATA + "/sobjects/Lead/00Q5g00000AAAAAAA1\"]")));

        ProcessInstance instance = start("sf-upsert-multi", Map.of("formId", "F-9"));

        assertThat(endedActivities(instance))
                .contains("multiple-sf-upsert-multi", "endMultiple-sf-upsert-multi")
                .doesNotContain("end-sf-upsert-multi");
    }

    @Test
    void aMalformedTokenAnswerFailsTheTaskAndSendsNoRecordRequest() {
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(post(urlEqualTo("/services/oauth2/token"))
                .willReturn(json(200, "<html>maintenance MARKER-body</html>")));

        assertThatThrownBy(() -> start("sf-delete", Map.of("taskId", TASK)))
                .hasStackTraceContaining("not a JSON object")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("MARKER-body"));
        WIREMOCK.verify(0, deleteRequestedFor(urlEqualTo(DATA + "/sobjects/Task/" + TASK)));
    }
}

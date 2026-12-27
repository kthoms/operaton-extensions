/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The derived idempotency key names the job, the place of the call in the process and the pass. A write that the
 * same execution passes twice (loop) or that sibling executions of one activity make (multi-instance, parallel
 * branches) must not send one key twice, or Stripe returns the first answer for the second write; and the retry of a
 * failed job must send the keys of its first attempt again, or a write that succeeded before the failure is carried
 * out twice.
 */
class StripeKeyCollisionTest {

    private static final WireMockServer WIREMOCK = StripeStubs.WIREMOCK;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void deploy() {
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(post("/v1/customers").willReturn(aResponse().withBody("{\"id\":\"cus_1\"}")));
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/key-loop.bpmn")
                .addClasspathResource("bpmn/key-multi-sequential.bpmn")
                .addClasspathResource("bpmn/key-multi-parallel.bpmn")
                .addClasspathResource("bpmn/key-parallel-gateway.bpmn")
                .addClasspathResource("bpmn/key-loop-one-job.bpmn")
                .addClasspathResource("bpmn/key-multi-sequential-retry.bpmn")
                .addClasspathResource("bpmn/key-multi-parallel-retry.bpmn")
                .deploy();
        engine.manageDeployment(deployment);
    }

    private static void drain(ProcessInstance instance) {
        for (int i = 0; i < 20; i++) {
            List<Job> jobs = engine.getManagementService()
                    .createJobQuery()
                    .processInstanceId(instance.getId())
                    .list();
            if (jobs.isEmpty()) {
                return;
            }
            jobs.forEach(j -> engine.getManagementService().executeJob(j.getId()));
        }
        throw new AssertionError("jobs never drained");
    }

    private static List<String> keys() {
        return WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v1/customers"))).stream()
                .map(r -> r.getHeader("Idempotency-Key"))
                .toList();
    }

    private static void assertDistinct(int expected) {
        List<String> keys = keys();
        assertThat(keys).hasSize(expected).doesNotHaveDuplicates();
    }

    @Test
    void aGatewayLoopPassingTheSameTaskTwiceSendsTwoDifferentKeys() {
        drain(engine.getRuntimeService().startProcessInstanceByKey("key-loop", Map.of("n", 0)));
        assertDistinct(2);
    }

    @Test
    void aSequentialMultiInstanceSendsOneDifferentKeyPerItem() {
        drain(engine.getRuntimeService()
                .startProcessInstanceByKey("key-multi-sequential", Map.of("items", List.of("a", "b", "c"))));
        assertDistinct(3);
    }

    @Test
    void aParallelMultiInstanceSendsOneDifferentKeyPerItem() {
        drain(engine.getRuntimeService()
                .startProcessInstanceByKey("key-multi-parallel", Map.of("items", List.of("a", "b", "c"))));
        assertDistinct(3);
    }

    @Test
    void aGatewayLoopInsideOneJobSendsTwoDifferentKeys() {
        drain(engine.getRuntimeService().startProcessInstanceByKey("key-loop-one-job", Map.of("n", 0)));
        assertDistinct(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"key-multi-sequential-retry", "key-multi-parallel-retry"})
    void theRetryOfAFailedMultiInstanceJobRepeatsTheKeysOfItsFirstAttempt(String process) {
        // the third item fails the job after the first two were carried out at Stripe; the engine creates the
        // executions of the multi-instance activity anew on the retry, the keys must not follow them
        WIREMOCK.stubFor(post("/v1/customers")
                .atPriority(1)
                .withRequestBody(containing("email=c%40b.c"))
                .willReturn(aResponse().withStatus(401).withBody("{\"error\":{\"type\":\"authentication_error\"}}")));
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey(process, Map.of("items", List.of("a", "b", "c")));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("HTTP 401");
        List<String> first = keys();
        assertThat(first).hasSize(3).doesNotHaveDuplicates();

        WIREMOCK.resetAll();
        WIREMOCK.stubFor(post("/v1/customers").willReturn(aResponse().withBody("{\"id\":\"cus_1\"}")));
        engine.getManagementService().executeJob(job.getId());

        assertThat(keys()).containsExactlyElementsOf(first);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }

    @Test
    void theSameTaskInTwoBranchesOfAParallelGatewaySendsTwoDifferentKeys() {
        drain(engine.getRuntimeService().startProcessInstanceByKey("key-parallel-gateway"));
        assertDistinct(2);
    }
}

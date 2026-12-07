/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.sms.callback.CallbackRequest;
import io.github.kthoms.operaton.connector.sms.callback.SmsCallbackHandler;
import io.github.kthoms.operaton.connector.sms.internal.Json;
import io.github.kthoms.operaton.connector.sms.provider.TestSignatures;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.migration.MigrationPlan;
import org.operaton.bpm.engine.repository.ProcessDefinition;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The send job's two phases (unbound while queued, bound to the instance from its last retry) against migration and
 * the end of the instance, the engine's retry behaviour for every other job under the wrapped failed-job command
 * factory, and the bounded retry of a correlation that meets a concurrent update.
 */
class SmsSendJobLifecycleTest extends AbstractSmsEngineTest {

    private static final String TO = "+4915112345678";

    @BeforeEach
    void gatewayDown() {
        WIREMOCK.stubFor(post(urlEqualTo("/gateway/sms"))
                .willReturn(aResponse().withStatus(503).withBody("down")));
    }

    private static void gatewayUp() {
        WIREMOCK.stubFor(post(urlEqualTo("/gateway/sms"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"messageId\":\"gw-1\",\"status\":\"queued\"}")));
    }

    /** Fails the send job until its retries are used up: it is bound to the instance with an incident. */
    private static String failUntilBound(ProcessInstance instance) {
        String jobId = sendJobs().get(0).getId();
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                    .isInstanceOf(SmsSendException.class);
        }
        JobEntity bound = sendJobs().get(0);
        // bound through its execution; the engine does not update a job's PROCESS_INSTANCE_ID_ column
        assertThat(bound.getExecutionId()).isEqualTo(instance.getId());
        assertThat(openIncidents(instance)).isEqualTo(1);
        return jobId;
    }

    private static long openIncidents(ProcessInstance instance) {
        return engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .incidentType(Incident.FAILED_JOB_HANDLER_TYPE)
                .count();
    }

    private static MigrationPlan planToNewVersion() {
        deploy("sms-roundtrip");
        List<ProcessDefinition> versions = engine.getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey("sms-roundtrip")
                .orderByProcessDefinitionVersion()
                .asc()
                .list();
        ProcessDefinition source = versions.get(versions.size() - 2);
        ProcessDefinition target = versions.get(versions.size() - 1);
        return engine.getRuntimeService()
                .createMigrationPlan(source.getId(), target.getId())
                .mapEqualActivities()
                .build();
    }

    private static void migrate(MigrationPlan plan, ProcessInstance instance) {
        engine.getRuntimeService()
                .newMigration(plan)
                .processInstanceIds(instance.getId())
                .execute();
    }

    @Test
    void queuedSendDoesNotBlockMigrationAndStillSendsAfterIt() {
        deploy("sms-roundtrip");
        ProcessInstance instance = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
        MigrationPlan plan = planToNewVersion();

        migrate(plan, instance);

        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getProcessDefinitionId())
                .isEqualTo(plan.getTargetProcessDefinitionId());
        gatewayUp();
        assertThat(runSendJobs()).isEqualTo(1);
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/gateway/sms")));
        assertThat(handler()
                        .handle(gatewayCallback((String) historic(instance, "smsReference"), "delivered"))
                        .body())
                .contains("correlated");
        assertThat(ended(instance)).isTrue();
    }

    @Test
    void failedSendBoundToTheInstanceRefusesMigrationUntilItIsRetriedOrDeleted() {
        deploy("sms-roundtrip");
        ProcessInstance instance = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
        String jobId = failUntilBound(instance);
        MigrationPlan plan = planToNewVersion();

        assertThatThrownBy(() -> migrate(plan, instance)).hasMessageContaining("contains not migrated");

        engine.getManagementService().deleteJob(jobId);
        migrate(plan, instance);
        assertThat(openIncidents(instance)).isZero();
    }

    @Test
    void endOfTheInstanceKeepsAQueuedSend() {
        deploy("sms-roundtrip");
        ProcessInstance instance = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
        String payloadId = sendJobs().get(0).getJobHandlerConfigurationRaw();

        engine.getRuntimeService().deleteProcessInstance(instance.getId(), "cancelled");

        assertThat(sendJobs()).hasSize(1);
        assertThat(storedMessage(payloadId)).isNotNull();
        gatewayUp();
        assertThat(runSendJobs()).isEqualTo(1);
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/gateway/sms")));
        assertThat(storedMessage(payloadId)).isNull();
    }

    @Test
    void endOfTheInstanceDeletesAFailedSendBoundToIt() {
        deploy("sms-roundtrip");
        ProcessInstance instance = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
        String payloadId = sendJobs().get(0).getJobHandlerConfigurationRaw();
        failUntilBound(instance);

        engine.getRuntimeService().deleteProcessInstance(instance.getId(), "cancelled");

        assertThat(sendJobs()).isEmpty();
        assertThat(storedMessage(payloadId))
                .as("the stored message goes with the job")
                .isNull();
        assertThat(engine.getRuntimeService()
                        .createIncidentQuery()
                        .incidentType(Incident.FAILED_JOB_HANDLER_TYPE)
                        .count())
                .isZero();
    }

    @Test
    void otherJobsKeepTheEnginesOwnRetryBehaviour() {
        assertThat(configuration().getFailedJobCommandFactory()).isInstanceOf(SmsJobRetryCommandFactory.class);
        deploy("async-retry");

        // an activity with its own cycle R2/PT7M: two retries, seven minutes apart, not the plugin's R3/PT1M
        ProcessInstance withCycle = engine.getRuntimeService().startProcessInstanceByKey("async-with-cycle");
        Job cycleJob = onlyJob(withCycle);
        long before = System.currentTimeMillis();
        assertThatThrownBy(() -> engine.getManagementService().executeJob(cycleJob.getId()))
                .hasMessageContaining("on purpose");
        Job retriedWithCycle = onlyJob(withCycle);
        assertThat(retriedWithCycle.getRetries()).isEqualTo(1);
        assertThat(retriedWithCycle.getDuedate().getTime())
                .isBetween(before + 7 * 60_000 - 5_000, System.currentTimeMillis() + 7 * 60_000 + 5_000);

        // an activity without a cycle: the engine's default, three attempts, retried at once
        ProcessInstance plain = engine.getRuntimeService().startProcessInstanceByKey("async-plain");
        Job plainJob = onlyJob(plain);
        assertThatThrownBy(() -> engine.getManagementService().executeJob(plainJob.getId()))
                .hasMessageContaining("on purpose");
        Job retriedPlain = onlyJob(plain);
        assertThat(retriedPlain.getRetries()).isEqualTo(2);
        assertThat(retriedPlain.getDuedate() == null
                        || retriedPlain.getDuedate().getTime() <= System.currentTimeMillis())
                .as("no back-off for a job without a cycle")
                .isTrue();
    }

    private static Job onlyJob(ProcessInstance instance) {
        return engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    @Test
    void correlationThatMeetsAConcurrentUpdateIsTriedAgain() {
        deploy("sms-roundtrip");
        ProcessInstance once = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
        SmsCallbackHandler twoConflicts = new SmsCallbackHandler(conflicting(2), registry());

        assertThat(twoConflicts
                        .handle(gatewayCallback((String) historic(once, "smsReference"), "delivered"))
                        .body())
                .contains("correlated");
        assertThat(ended(once)).isTrue();

        ProcessInstance always = start("sms-roundtrip", "cfg", "gateway", "to", TO, "text", "Hi");
        SmsCallbackHandler threeConflicts = new SmsCallbackHandler(conflicting(3), registry());
        SmsCallbackHandler.Response refused =
                threeConflicts.handle(gatewayCallback((String) historic(always, "smsReference"), "delivered"));
        assertThat(refused.status()).isEqualTo(409);
        assertThat(ended(always)).isFalse();
    }

    /** The engine, whose correlations fail with a concurrent update {@code conflicts} times before they run. */
    private static ProcessEngine conflicting(int conflicts) {
        ProcessEngine real = engine.getProcessEngine();
        RuntimeService realRuntime = real.getRuntimeService();
        AtomicInteger remaining = new AtomicInteger(conflicts);
        RuntimeService runtime = proxy(RuntimeService.class, realRuntime, (method, args) -> {
            Object result = invoke(method, realRuntime, args);
            if (result instanceof MessageCorrelationBuilder builder) {
                return conflictingBuilder(builder, remaining);
            }
            return result;
        });
        return proxy(
                ProcessEngine.class,
                real,
                (method, args) -> method.getName().equals("getRuntimeService") ? runtime : invoke(method, real, args));
    }

    private static MessageCorrelationBuilder conflictingBuilder(
            MessageCorrelationBuilder builder, AtomicInteger remaining) {
        return proxy(MessageCorrelationBuilder.class, builder, (method, args) -> {
            if (method.getName().equals("correlateWithResult") && remaining.getAndDecrement() > 0) {
                throw new OptimisticLockingException("simulated concurrent update");
            }
            Object result = invoke(method, builder, args);
            return result == builder ? conflictingBuilder(builder, remaining) : result;
        });
    }

    private interface Call {
        Object apply(Method method, Object[] args) throws Throwable;
    }

    private static <T> T proxy(Class<T> type, T target, Call call) {
        return type.cast(Proxy.newProxyInstance(
                SmsSendJobLifecycleTest.class.getClassLoader(),
                new Class<?>[] {type},
                (proxy, method, args) -> call.apply(method, args)));
    }

    private static Object invoke(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static CallbackRequest gatewayCallback(String reference, String status) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("reference", reference);
        fields.put("messageId", "gw-1");
        fields.put("status", status);
        String body = Json.write(fields);
        return new CallbackRequest(
                "gateway",
                "POST",
                Map.of(
                        "Content-Type", List.of("application/json"),
                        "X-Sms-Signature",
                                List.of(TestSignatures.gateway(TestProviders.GATEWAY_CALLBACK_SECRET, body))),
                null,
                body);
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * The issue's scenario on an embedded engine with the environment provider: the token comes from the environment
 * variable {@code OPERATON_SECRET_CRM_API_TOKEN} (set by Surefire, a throwaway value), reaches the delegate and the
 * bean method, and is found nowhere in the database or the logs; every attempt to store it fails the command.
 */
@Deployment(resources = "processes/crm-sync.bpmn")
class SecretFunctionEngineTest {

    static final String TOKEN = "env-crm-token-0001";

    final CrmClient crm = new CrmClient();
    final JavaDelegate copyingDelegate =
            execution -> execution.setVariable("authorizationHeader", "Bearer " + execution.getVariable("apiToken"));
    final JavaDelegate transientDelegate = execution -> {
        execution.setVariable(
                "tokenForLaterStep", Variables.stringValue((String) execution.getVariable("apiToken"), true));
        execution.setVariable("step", "done");
    };
    final JavaDelegate bytesDelegate = execution -> execution.setVariable(
            "blob", ("{\"auth\":\"" + execution.getVariable("apiToken") + "\"}").getBytes(StandardCharsets.UTF_8));
    final JavaDelegate fileDelegate = execution -> execution.setVariable(
            "upload",
            Variables.fileValue("credentials.json")
                    .file(("token=" + execution.getVariable("apiToken")).getBytes(StandardCharsets.UTF_8))
                    .create());

    @RegisterExtension
    final ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurator(cfg -> {
                cfg.setBeans(Map.of(
                        "crmClient",
                        crm,
                        "copyingDelegate",
                        copyingDelegate,
                        "transientDelegate",
                        transientDelegate,
                        "bytesDelegate",
                        bytesDelegate,
                        "fileDelegate",
                        fileDelegate));
                cfg.getProcessEnginePlugins().add(new SecretsProviderPlugin());
            })
            .closeEngineAfterEachTest()
            .build();

    Database database;

    @BeforeEach
    void setUp() {
        database = new Database(engine.getProcessEngine());
        assertThat(System.getenv("OPERATON_SECRET_CRM_API_TOKEN"))
                .as("set by the Surefire configuration of this module")
                .isEqualTo(TOKEN);
    }

    @Test
    void theSecretReachesTheDelegateAndTheExpressionButIsStoredNowhere() {
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("crm-sync", Map.of("customerId", "C-4711"));

        assertThat(instance.isEnded()).isTrue();
        assertThat(crm.delegateCalls).hasSize(1);
        Map<String, Object> call = crm.delegateCalls.get(0);
        assertThat(call.get("apiToken")).isEqualTo(TOKEN);
        assertThat(call.get("headers")).isEqualTo("{X-Api-Key=" + TOKEN + "}");
        assertThat(call.get("apiTokenTransient")).isEqualTo(true);
        assertThat(crm.sendCalls).containsExactly(TOKEN + "|C-4711");

        // values that are not secrets are stored as usual
        assertThat(historicVariables(instance.getId()))
                .containsEntry("customerId", "C-4711")
                .containsEntry("customer", "C-4711")
                .containsEntry("crmReference", "CRM-C-4711")
                .containsEntry("crmStatus", "sent")
                .doesNotContainKeys("apiToken", "headers");
        assertThat(database.tableCount()).isGreaterThan(40);
        assertThat(database.columnsContaining("C-4711")).isNotEmpty(); // the search works
        assertThat(database.columnsContaining(TOKEN)).isEmpty();
    }

    @Test
    void theSecretIsNotLoggedEvenAtTraceLevel() {
        try (CapturedLogs logs = new CapturedLogs()) {
            engine.getRuntimeService().startProcessInstanceByKey("crm-sync", Map.of("customerId", "C-0815"));

            assertThat(logs.text()).contains("C-0815"); // the engine logs mapped values at debug level
            assertThat(logs.text()).doesNotContain(TOKEN);
        }
    }

    @Test
    void anOutputParameterThatCopiesTheSecretFailsAndStoresNothing() {
        Throwable failure =
                catchThrowable(() -> engine.getRuntimeService().startProcessInstanceByKey("leak-output-parameter"));

        assertLeak(failure, "'stolenToken'");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
        assertThat(database.columnsContaining(TOKEN)).isEmpty();
    }

    @Test
    void aResultVariableThatReceivesTheSecretFails() {
        Throwable failure =
                catchThrowable(() -> engine.getRuntimeService().startProcessInstanceByKey("leak-result-variable"));

        assertLeak(failure, "'token'");
        assertThat(database.columnsContaining(TOKEN)).isEmpty();
    }

    @Test
    void aDelegateThatStoresTextContainingTheSecretFails() {
        Throwable failure =
                catchThrowable(() -> engine.getRuntimeService().startProcessInstanceByKey("leak-delegate-copy"));

        assertLeak(failure, "'authorizationHeader'");
        assertThat(database.columnsContaining(TOKEN)).isEmpty();
    }

    @Test
    void aLeakInAJobFailsTheJobAndEndsInAnIncident() {
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("leak-async");
        Job job = engine.getManagementService().createJobQuery().singleResult();

        for (int attempt = 0; attempt < 3; attempt++) {
            Throwable failure =
                    catchThrowable(() -> engine.getManagementService().executeJob(job.getId()));
            assertLeak(failure, "'token'");
        }

        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident).isNotNull();
        assertThat(incident.getIncidentMessage())
                .contains("Variable 'token' would store a secret value")
                .doesNotContain(TOKEN);
        assertThat(engine.getManagementService().getJobExceptionStacktrace(job.getId()))
                .contains(SecretLeakException.class.getName())
                .doesNotContain(TOKEN);
        assertThat(database.columnsContaining(TOKEN)).isEmpty();
    }

    @Test
    void bytesAndFilesThatContainTheSecretAreRefused() {
        SendModel.deployDelegate(engine.getProcessEngine(), "write-bytes", "bytesDelegate");
        SendModel.deployDelegate(engine.getProcessEngine(), "write-file", "fileDelegate");
        try {
            assertLeak(
                    catchThrowable(() -> engine.getRuntimeService().startProcessInstanceByKey("write-bytes")),
                    "'blob'");
            assertLeak(
                    catchThrowable(() -> engine.getRuntimeService().startProcessInstanceByKey("write-file")),
                    "'upload'");
            assertThat(database.columnsContaining(TOKEN)).isEmpty();
        } finally {
            SendModel.undeploy(engine.getProcessEngine());
        }
    }

    @Test
    void anUnknownSecretFailsTheActivityWithAClearError() {
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("unknown-secret");
        Job job = engine.getManagementService().createJobQuery().singleResult();

        Throwable failure = catchThrowable(() -> engine.getManagementService().executeJob(job.getId()));

        assertThat(causeOfType(failure, SecretNotFoundException.class))
                .hasMessage("Secret 'crm/missing-token' was not found (environment: environment variable"
                        + " OPERATON_SECRET_CRM_MISSING_TOKEN is not set)");
        assertThat(engine.getManagementService()
                        .createJobQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getExceptionMessage())
                .contains("Secret 'crm/missing-token' was not found");
        assertThat(crm.delegateCalls).isEmpty();
    }

    @Test
    void aTransientVariableMayHoldTheSecret() {
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("transient-copy");

        assertThat(instance.isEnded()).isTrue();
        assertThat(historicVariables(instance.getId())).containsOnlyKeys("step");
        assertThat(database.columnsContaining(TOKEN)).isEmpty();
    }

    @Test
    void outsideAProcessExecutionTheFunctionIsRefused() {
        assertThat(catchThrowable(() -> SecretFunctions.secret("crm/api-token")))
                .isInstanceOf(SecretsProviderException.class)
                .hasMessage(SecretFunctions.REFUSAL);
    }

    private Map<String, Object> historicVariables(String processInstanceId) {
        Map<String, Object> values = new HashMap<>();
        for (HistoricVariableInstance variable : engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .list()) {
            values.put(variable.getName(), variable.getValue());
        }
        return values;
    }

    static void assertLeak(Throwable failure, String variable) {
        assertThat(failure).as("the command must fail").isNotNull();
        assertThat(causeOfType(failure, SecretLeakException.class))
                .hasMessageStartingWith("Variable " + variable + " would store a secret value.")
                .hasMessageNotContaining("crm/api-token");
        for (Throwable t = failure; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage())).doesNotContain(TOKEN);
        }
    }

    static <T extends Throwable> T causeOfType(Throwable failure, Class<T> type) {
        List<Throwable> chain = new ArrayList<>();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            chain.add(t);
            if (type.isInstance(t)) {
                return type.cast(t);
            }
        }
        throw new AssertionError("no " + type.getSimpleName() + " in " + chain);
    }
}

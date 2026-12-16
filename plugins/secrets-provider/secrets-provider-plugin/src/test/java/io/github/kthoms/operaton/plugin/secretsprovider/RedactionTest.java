/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import static io.github.kthoms.operaton.plugin.secretsprovider.SecretFunctionEngineTest.TOKEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Exceptions whose messages carry a secret value (an expression language type error, a client exception that echoes
 * the token) reach the job, the incident, the history job log and the logs with the value replaced by ***.
 */
@Deployment(resources = "processes/crm-sync.bpmn")
class RedactionTest {

    final JavaDelegate echoingDelegate = execution -> {
        throw new IllegalStateException(
                "CRM answered 401 for Authorization: Bearer " + execution.getVariable("apiToken"));
    };

    final CrmClient crm = new CrmClient();
    final JavaDelegate causeOnlyDelegate = execution -> {
        throw new IllegalStateException(
                "CRM call failed", new IOException("server echoed Bearer " + execution.getVariable("apiToken")));
    };
    final JavaDelegate suppressedDelegate = execution -> {
        IllegalStateException failure = new IllegalStateException("CRM call failed, see suppressed");
        failure.addSuppressed(new IllegalArgumentException("header was " + execution.getVariable("apiToken")));
        throw failure;
    };

    @RegisterExtension
    final ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurator(cfg -> {
                cfg.setBeans(Map.of(
                        "echoingDelegate",
                        echoingDelegate,
                        "causeOnlyDelegate",
                        causeOnlyDelegate,
                        "suppressedDelegate",
                        suppressedDelegate,
                        "crmClient",
                        crm));
                cfg.getProcessEnginePlugins().add(new SecretsProviderPlugin());
            })
            .closeEngineAfterEachTest()
            .build();

    private void failUntilIncident(String processKey, String expectedFragment) {
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey(processKey);
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        try (CapturedLogs logs = new CapturedLogs()) {
            for (int attempt = 0; attempt < 3; attempt++) {
                Throwable failure =
                        catchThrowable(() -> engine.getManagementService().executeJob(job.getId()));
                assertThat(failure).isNotNull();
                for (Throwable t = failure; t != null; t = t.getCause()) {
                    assertThat(String.valueOf(t.getMessage())).doesNotContain(TOKEN);
                }
            }
            assertThat(logs.text()).contains(expectedFragment).doesNotContain(TOKEN);
        }
        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentMessage())
                .contains(expectedFragment)
                .contains("secret value redacted")
                .doesNotContain(TOKEN);
        assertThat(engine.getManagementService().getJobExceptionStacktrace(job.getId()))
                .contains("***")
                .doesNotContain(TOKEN);
        assertThat(engine.getHistoryService()
                        .createHistoricJobLogQuery()
                        .jobId(job.getId())
                        .failureLog()
                        .list())
                .hasSize(3)
                .allSatisfy(log -> {
                    assertThat(log.getJobExceptionMessage()).doesNotContain(TOKEN);
                    assertThat(engine.getHistoryService().getHistoricJobLogExceptionStacktrace(log.getId()))
                            .doesNotContain(TOKEN);
                });
        assertThat(new Database(engine.getProcessEngine()).columnsContaining(TOKEN))
                .isEmpty();
    }

    @Test
    void anExpressionTypeErrorDoesNotRevealTheValue() {
        failUntilIncident("coercion-error", "Cannot coerce");
    }

    @Test
    void aDelegateExceptionThatEchoesTheTokenIsScrubbed() {
        failUntilIncident("echoing-failure", "CRM answered 401 for Authorization: Bearer ***");
    }

    @Test
    void aSecretOnlyInACauseIsScrubbed() {
        deployAsync("cause-only", "causeOnlyDelegate");
        failUntilIncident("cause-only", "CRM call failed");
    }

    @Test
    void aSecretOnlyInASuppressedExceptionIsScrubbed() {
        deployAsync("suppressed", "suppressedDelegate");
        failUntilIncident("suppressed", "CRM call failed, see suppressed");
    }

    @Test
    void aCommandThatResolvedNoSecretGetsItsExceptionsUnchanged() {
        SendModel.send(engine.getProcessEngine(), crm, "crm/api-token"); // the token is now cached

        Throwable matching = catchThrowable(() -> engine.getRuntimeService().correlateMessage(TOKEN));
        Throwable other = catchThrowable(() -> engine.getRuntimeService().correlateMessage("not-a-secret-value"));

        assertThat(matching.getClass()).isEqualTo(other.getClass());
        assertThat(matching.getMessage().replace(TOKEN, "X"))
                .isEqualTo(other.getMessage().replace("not-a-secret-value", "X"));
    }

    private void deployAsync(String key, String delegateBean) {
        String bpmn = SendModel.bpmn(key, "crm/api-token")
                .replace(
                        "operaton:expression=\"${crmClient.send(apiToken, 'c-7')}\"",
                        "operaton:asyncBefore=\"true\" operaton:delegateExpression=\"${" + delegateBean + "}\"");
        engine.getRepositoryService()
                .createDeployment()
                .name("send-model")
                .addString(key + ".bpmn", bpmn)
                .deploy();
    }

    @AfterEach
    void undeploy() {
        SendModel.undeploy(engine.getProcessEngine());
    }
}

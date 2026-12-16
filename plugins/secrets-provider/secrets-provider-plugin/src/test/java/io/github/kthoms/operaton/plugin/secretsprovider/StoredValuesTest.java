/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import static io.github.kthoms.operaton.plugin.secretsprovider.SecretFunctionEngineTest.TOKEN;
import static io.github.kthoms.operaton.plugin.secretsprovider.SecretFunctionEngineTest.assertLeak;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.externaltask.LockedExternalTask;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;
import org.operaton.spin.plugin.variable.SpinValues;

/**
 * The leak check covers the values a command stores after resolving a secret (a decision's history, Spin JSON
 * values, JSON object values; the Spin plugin registered after this one), and compares nothing in commands that
 * resolved no secret (message correlation, external task completion by another caller): those learn nothing.
 */
@Deployment(resources = {"processes/crm-sync.bpmn", "processes/token-echo.dmn"})
class StoredValuesTest {

    final CrmClient crm = new CrmClient();
    final JavaDelegate spinJsonDelegate = execution -> execution.setVariable(
            "payload",
            SpinValues.jsonValue("{\"auth\":\"" + execution.getVariable("apiToken") + "\"}")
                    .create());
    final JavaDelegate jsonObjectDelegate = execution -> execution.setVariable(
            "request",
            Variables.objectValue(Map.of("auth", execution.getVariable("apiToken")))
                    .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                    .create());

    @RegisterExtension
    final ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurator(cfg -> {
                cfg.setBeans(Map.of(
                        "crmClient",
                        crm,
                        "spinJsonDelegate",
                        spinJsonDelegate,
                        "jsonObjectDelegate",
                        jsonObjectDelegate));
                cfg.getProcessEnginePlugins().add(new SecretsProviderPlugin());
                cfg.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
            })
            .closeEngineAfterEachTest()
            .build();

    @AfterEach
    void undeploy() {
        SendModel.undeploy(engine.getProcessEngine());
    }

    @Test
    void aDecisionWhoseHistoryWouldHoldTheTokenFails() {
        Throwable failure =
                catchThrowable(() -> engine.getRuntimeService().startProcessInstanceByKey("score-customer"));

        assertThat(SecretFunctionEngineTest.causeOfType(failure, SecretLeakException.class))
                .hasMessageContaining("would store a secret value");
        assertThat(engine.getHistoryService()
                        .createHistoricDecisionInstanceQuery()
                        .count())
                .isZero();
        assertThat(new Database(engine.getProcessEngine()).columnsContaining(TOKEN))
                .isEmpty();
    }

    @Test
    void spinJsonAndJsonObjectValuesWithTheTokenAreRefused() {
        SendModel.deployDelegate(engine.getProcessEngine(), "write-spin", "spinJsonDelegate");
        SendModel.deployDelegate(engine.getProcessEngine(), "write-object", "jsonObjectDelegate");

        assertLeak(
                catchThrowable(() -> engine.getRuntimeService().startProcessInstanceByKey("write-spin")), "'payload'");
        assertLeak(
                catchThrowable(() -> engine.getRuntimeService().startProcessInstanceByKey("write-object")),
                "'request'");
        assertThat(new Database(engine.getProcessEngine()).columnsContaining(TOKEN))
                .isEmpty();
    }

    @Test
    void messagePayloadsAndExternalTaskResultsOfOtherCallersAreNotCompared() {
        engine.getRuntimeService().startProcessInstanceByKey("crm-sync", Map.of("customerId", "C-1")); // now cached
        engine.getRuntimeService().startProcessInstanceByKey("wait-for-input");

        // a caller who already holds the token may store it: the engine did not hand it out in this command,
        // and refusing it would tell any caller which of its guesses is a secret
        engine.getRuntimeService()
                .createMessageCorrelation("customer-confirmed")
                .setVariable("confirmation", "token=" + TOKEN)
                .correlate();
        List<LockedExternalTask> tasks = engine.getExternalTaskService()
                .fetchAndLock(1, "worker")
                .topic("enrich-customer", 60_000)
                .execute();
        engine.getExternalTaskService().complete(tasks.get(0).getId(), "worker", Map.of("credentials", TOKEN));

        try {
            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .variableName("credentials")
                            .singleResult()
                            .getValue())
                    .isEqualTo(TOKEN);
        } finally {
            // the shared in-memory database must not keep the token for the other tests' scans
            engine.getHistoryService()
                    .createHistoricProcessInstanceQuery()
                    .list()
                    .forEach(instance -> engine.getHistoryService().deleteHistoricProcessInstance(instance.getId()));
        }
    }
}

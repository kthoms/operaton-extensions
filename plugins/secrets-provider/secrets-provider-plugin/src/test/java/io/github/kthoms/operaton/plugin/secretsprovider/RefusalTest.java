/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.filter.Filter;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.el.ExpressionManager;
import org.operaton.bpm.engine.task.TaskQuery;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * secret() resolves only inside a running process instance. A saved task filter (whose expressions anyone who may
 * create filters writes), a query, a decision evaluated through the API and code outside a command get one fixed
 * refusal, decided before any lookup: the same answer for a secret that exists and one that does not.
 */
@Deployment(
        resources = {
            "processes/crm-sync.bpmn",
            "processes/token-check.dmn",
            "processes/conditional-start.bpmn",
            "processes/case-with-secret.cmmn"
        })
class RefusalTest {

    final CrmClient crm = new CrmClient();
    final List<Throwable> probeFailures = new ArrayList<>();

    /** Inside a running process instance: calls the function directly, and through an expression it builds. */
    final JavaDelegate probe = execution -> {
        probeFailures.add(catchThrowable(() -> SecretFunctions.secret("crm/api-token")));
        ExpressionManager expressions = Context.getProcessEngineConfiguration().getExpressionManager();
        probeFailures.add(catchThrowable(
                () -> expressions.createExpression("${secret('crm/api-token')}").getValue(execution)));
    };

    /** A bean evaluated next to a secret entry of the same input parameter map. */
    public final class SiblingProbe {
        public String call() {
            probeFailures.add(catchThrowable(() -> SecretFunctions.secret("crm/api-token")));
            return "sibling";
        }
    }

    /** A bean that a condition evaluated through the API calls. */
    public final class ConditionProbe {
        public boolean check() {
            probeFailures.add(catchThrowable(() -> SecretFunctions.secret("crm/api-token")));
            return false;
        }
    }

    @RegisterExtension
    final ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurator(cfg -> {
                cfg.setBeans(Map.of(
                        "crmClient",
                        crm,
                        "probe",
                        probe,
                        "conditionProbe",
                        new ConditionProbe(),
                        "sibling",
                        new SiblingProbe()));
                // allowed here on purpose: the function must refuse even where expressions in queries are allowed
                cfg.setEnableExpressionsInAdhocQueries(true);
                cfg.getProcessEnginePlugins().add(new SecretsProviderPlugin());
            })
            .closeEngineAfterEachTest()
            .build();

    private Throwable listFilter(String assigneeExpression) {
        TaskQuery query = engine.getTaskService().createTaskQuery().taskAssigneeExpression(assigneeExpression);
        Filter filter = engine.getFilterService()
                .newTaskFilter("probe " + assigneeExpression.hashCode())
                .setOwner("mallory")
                .setQuery(query);
        engine.getFilterService().saveFilter(filter);
        return catchThrowable(() -> engine.getFilterService().list(filter.getId()));
    }

    private static List<String> messages(Throwable failure) {
        List<String> messages = new ArrayList<>();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            messages.add(t.getClass().getName() + ": " + t.getMessage());
        }
        return messages;
    }

    @Test
    void aSavedFilterThatCallsSecretIsRefusedTheSameWayForExistingAndMissingSecrets() {
        Throwable existing = listFilter("${secret('crm/api-token')}");
        Throwable oracle = listFilter("${secret('crm/api-token').startsWith('e') ? 'demo' : 'nobody'}");
        Throwable missing = listFilter("${secret('crm/no-such-secret')}");

        for (Throwable failure : List.of(existing, oracle, missing)) {
            assertThat(SecretFunctionEngineTest.causeOfType(failure, SecretsProviderException.class))
                    .hasMessage(SecretFunctions.REFUSAL);
            assertThat(messages(failure)).noneMatch(m -> m.contains(SecretFunctionEngineTest.TOKEN));
        }
        assertThat(rootMessage(existing)).isEqualTo(rootMessage(missing)).isEqualTo(rootMessage(oracle));
    }

    @Test
    void aQueryWithAnExpressionIsRefused() {
        Throwable failure = catchThrowable(() -> engine.getTaskService()
                .createTaskQuery()
                .taskAssigneeExpression("${secret('crm/api-token')}")
                .list());
        assertThat(rootMessage(failure)).isEqualTo(SecretFunctions.REFUSAL);
    }

    @Test
    void aDecisionEvaluatedThroughTheApiIsRefused() {
        Throwable failure = catchThrowable(() ->
                engine.getDecisionService().evaluateDecisionTableByKey("token-check", Variables.createVariables()));
        assertThat(SecretFunctionEngineTest.causeOfType(failure, SecretsProviderException.class))
                .hasMessage(SecretFunctions.REFUSAL);
    }

    @Test
    void javaCodeInsideAProcessInstanceIsRefused() {
        engine.getRuntimeService().startProcessInstanceByKey("probe");

        assertThat(probeFailures)
                .hasSize(2)
                .allSatisfy(failure -> assertThat(rootMessage(failure)).isEqualTo(SecretFunctions.REFUSAL));
    }

    @Test
    void aSiblingOfASecretEntryInTheSameInputParameterIsRefused() {
        String bpmn = SendModel.bpmn("sibling-map", "crm/api-token")
                .replace(
                        "<operaton:inputParameter name=\"apiToken\">${secret('crm/api-token')}</operaton:inputParameter>",
                        "<operaton:inputParameter name=\"apiToken\">${secret('crm/api-token')}</operaton:inputParameter>"
                                + "<operaton:inputParameter name=\"headers\"><operaton:map>"
                                + "<operaton:entry key=\"a\">${secret('crm/api-token')}</operaton:entry>"
                                + "<operaton:entry key=\"b\">${sibling.call()}</operaton:entry>"
                                + "<operaton:entry key=\"c\">${secret('crm/api-token')}</operaton:entry>"
                                + "</operaton:map></operaton:inputParameter>");
        engine.getRepositoryService()
                .createDeployment()
                .name("send-model")
                .addString("sibling.bpmn", bpmn)
                .deploy();
        try {
            engine.getRuntimeService().startProcessInstanceByKey("sibling-map");

            assertThat(crm.sendCalls).containsExactly(SecretFunctionEngineTest.TOKEN + "|c-7");
            assertThat(probeFailures).hasSize(1);
            assertThat(rootMessage(probeFailures.get(0))).isEqualTo(SecretFunctions.REFUSAL);
        } finally {
            SendModel.undeploy(engine.getProcessEngine());
        }
    }

    @Test
    void aConditionEvaluatedThroughTheApiIsRefused() {
        engine.getRuntimeService().createConditionEvaluation().evaluateStartConditions();

        assertThat(probeFailures).hasSize(1);
        assertThat(rootMessage(probeFailures.get(0))).isEqualTo(SecretFunctions.REFUSAL);
    }

    @Test
    void aCaseExecutionIsRefused() {
        Throwable failure = catchThrowable(() -> engine.getCaseService().createCaseInstanceByKey("case-with-secret"));
        assertThat(rootMessage(failure)).isEqualTo(SecretFunctions.REFUSAL);
    }

    private static String rootMessage(Throwable failure) {
        return SecretFunctionEngineTest.causeOfType(failure, SecretsProviderException.class)
                .getMessage();
    }
}

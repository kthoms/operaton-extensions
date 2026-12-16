/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.idempotentstart;

import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.REJECT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.idempotentstart.Engines.OpenEngine;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resources;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** Reject mode on a real engine: what is a duplicate, what is not, and when a key is free again. */
class RejectModeTest {

    private OpenEngine open;
    private ProcessEngine engine;
    private RuntimeService runtime;

    @BeforeEach
    void startEngine() {
        open = Engines.open(Engines.plugin(StartRule.of("order-*", REJECT)));
        engine = open.engine();
        runtime = engine.getRuntimeService();
        Engines.deploy(
                engine,
                Models.waiting("order-intake"),
                Models.waiting("invoice"),
                Models.straightThrough("order-quick"),
                Models.failing("order-failing"),
                Models.startedByMessage("order-by-message"),
                Models.callingWithBusinessKey("parent", "order-intake"),
                Models.startingFromADelegate("starter"));
    }

    @AfterEach
    void closeEngine() {
        open.close();
    }

    private long running(String key, String businessKey) {
        return runtime.createProcessInstanceQuery()
                .processDefinitionKey(key)
                .processInstanceBusinessKey(businessKey)
                .count();
    }

    private void completeTask(String processInstanceId) {
        engine.getTaskService()
                .complete(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(processInstanceId)
                        .singleResult()
                        .getId());
    }

    @Test
    void aSecondStartWithTheSameBusinessKeyIsRejectedWithTheExistingInstance() {
        ProcessInstance first = runtime.startProcessInstanceByKey("order-intake", "4711", Map.of("amount", 10));

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-intake", "4711", Map.of("amount", 20)))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                .hasMessage("Duplicate start of process definition 'order-intake' with business key '4711' (no"
                        + " tenant): the process instance " + first.getId() + " is still running")
                .satisfies(e -> {
                    DuplicateProcessInstanceException d = (DuplicateProcessInstanceException) e;
                    assertThat(d.getProcessDefinitionKey()).isEqualTo("order-intake");
                    assertThat(d.getBusinessKey()).isEqualTo("4711");
                    assertThat(d.getTenantId()).isNull();
                    assertThat(d.getExistingProcessInstanceId()).isEqualTo(first.getId());
                    assertThat(d.isExistingEnded()).isFalse();
                });

        assertThat(running("order-intake", "4711")).isEqualTo(1);
        assertThat(runtime.getVariable(first.getId(), "amount")).isEqualTo(10);
        assertThat(Engines.guardRows(engine)).isEqualTo(1);
    }

    @Test
    void otherBusinessKeysAndOtherDefinitionsAreNotDuplicates() {
        runtime.startProcessInstanceByKey("order-intake", "4711");
        runtime.startProcessInstanceByKey("order-intake", "4712");
        // another guarded definition with the same business key
        runtime.startProcessInstanceByKey("order-by-message", "4711");

        assertThat(running("order-intake", "4711")).isEqualTo(1);
        assertThat(running("order-intake", "4712")).isEqualTo(1);
        assertThat(running("order-by-message", "4711")).isEqualTo(1);
        assertThat(Engines.guardRows(engine)).isEqualTo(3);
    }

    @Test
    void aDefinitionThatMatchesNoRuleIsNotGuarded() {
        runtime.startProcessInstanceByKey("invoice", "4711");
        runtime.startProcessInstanceByKey("invoice", "4711");

        assertThat(running("invoice", "4711")).isEqualTo(2);
        assertThat(Engines.guardRows(engine)).isZero();
    }

    @Test
    void instancesWithoutBusinessKeyAreNotGuarded() {
        runtime.startProcessInstanceByKey("order-intake");
        runtime.startProcessInstanceByKey("order-intake");
        runtime.startProcessInstanceByKey("order-intake", "");
        runtime.startProcessInstanceByKey("order-intake", "");

        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("order-intake")
                        .count())
                .isEqualTo(4);
        assertThat(Engines.guardRows(engine)).isZero();
    }

    @Test
    void theKeyIsFreeAgainWhenTheInstanceEnds() {
        ProcessInstance first = runtime.startProcessInstanceByKey("order-intake", "4711");
        completeTask(first.getId());
        assertThat(Engines.guardRows(engine)).isZero();

        ProcessInstance second = runtime.startProcessInstanceByKey("order-intake", "4711");

        assertThat(second.getId()).isNotEqualTo(first.getId());
        assertThat(running("order-intake", "4711")).isEqualTo(1);
    }

    @Test
    void theKeyIsFreeAgainWhenTheInstanceIsCancelledAlsoWithoutCustomListeners() {
        ProcessInstance first = runtime.startProcessInstanceByKey("order-intake", "4711");
        runtime.deleteProcessInstance(first.getId(), "cancelled");
        runtime.startProcessInstanceByKey("order-intake", "4711");

        ProcessInstance second = runtime.createProcessInstanceQuery()
                .processInstanceBusinessKey("4711")
                .singleResult();
        runtime.deleteProcessInstance(second.getId(), "cancelled", true);
        assertThat(Engines.guardRows(engine)).isZero();

        runtime.startProcessInstanceByKey("order-intake", "4711");
        assertThat(running("order-intake", "4711")).isEqualTo(1);
    }

    @Test
    void anInstanceThatEndsInItsStartTransactionDoesNotBlockTheKey() {
        runtime.startProcessInstanceByKey("order-quick", "4711");
        runtime.startProcessInstanceByKey("order-quick", "4711");

        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("order-quick")
                        .processInstanceBusinessKey("4711")
                        .finished()
                        .count())
                .isEqualTo(2);
        assertThat(Engines.guardRows(engine)).isZero();
    }

    @Test
    void aStartThatFailsLaterLeavesNoGuardRowBehind() {
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-failing", "4711"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("boom");
        }
        assertThat(Engines.guardRows(engine)).isZero();
    }

    @Test
    void theInstantiationBuilderAndSkippedListenersAreGuardedToo() {
        runtime.createProcessInstanceByKey("order-intake")
                .businessKey("4711")
                .startBeforeActivity(Models.TASK)
                .execute();

        assertThatThrownBy(() -> runtime.createProcessInstanceByKey("order-intake")
                        .businessKey("4711")
                        .startBeforeActivity(Models.TASK)
                        .execute(true, true))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
        assertThat(running("order-intake", "4711")).isEqualTo(1);
    }

    @Test
    void aStartByMessageIsGuarded() {
        runtime.startProcessInstanceByMessage("order-received", "4711");

        assertThatThrownBy(() -> runtime.startProcessInstanceByMessage("order-received", "4711"))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                .hasMessageContaining("'order-by-message'");
        assertThatThrownBy(() -> runtime.createMessageCorrelation("order-received")
                        .processInstanceBusinessKey("4711")
                        .correlateStartMessage())
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
        assertThat(running("order-by-message", "4711")).isEqualTo(1);
    }

    @Test
    void aStartByStartFormIsGuarded() {
        String definitionId = engine.getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey("order-intake")
                .singleResult()
                .getId();
        engine.getFormService().submitStartForm(definitionId, "4711", Map.of());

        assertThatThrownBy(() -> engine.getFormService().submitStartForm(definitionId, "4711", Map.of()))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
        assertThat(running("order-intake", "4711")).isEqualTo(1);
    }

    @Test
    void aCallActivityThatWouldStartADuplicateFailsTheCallingStart() {
        runtime.startProcessInstanceByKey("order-intake", "4711");

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("parent", "4711"))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                .hasMessageContaining("'order-intake' with business key '4711'");
        assertThat(running("parent", "4711")).isZero();
        assertThat(running("order-intake", "4711")).isEqualTo(1);

        // the call activity itself is guarded: a parent with a new key starts its called instance once
        runtime.startProcessInstanceByKey("parent", "4712");
        assertThat(running("order-intake", "4712")).isEqualTo(1);
    }

    @Test
    void aStartFromInsideAnotherCommandFailsThatCommand() {
        runtime.startProcessInstanceByKey("order-intake", "4711");

        assertThatThrownBy(() ->
                        runtime.startProcessInstanceByKey("starter", Map.of("otherKey", "order-intake", "key", "4711")))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("starter")
                        .count())
                .isZero();
    }

    @Test
    void aStaleGuardRowOfAVanishedInstanceIsReplaced() {
        Engines.sql(
                engine,
                "INSERT INTO " + GuardTable.NAME + " (" + GuardTable.COLUMNS
                        + ") VALUES ('order-intake', '4711', '', 'no-such-instance', 0)");

        ProcessInstance instance = runtime.startProcessInstanceByKey("order-intake", "4711");

        assertThat(running("order-intake", "4711")).isEqualTo(1);
        assertThat(Engines.guardRows(engine)).isEqualTo(1);
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-intake", "4711"))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                .hasMessageContaining(instance.getId());
    }

    @Test
    void theGuardRunsBeforeTheStartListenersOfTheModel() {
        engine.getRepositoryService()
                .createDeployment()
                .addString("listened.bpmn", Models.waitingWithStartListener("order-listened"))
                .deploy();
        Models.CountingListener.CALLS.set(0);
        runtime.startProcessInstanceByKey("order-listened", "4711");
        assertThat(Models.CountingListener.CALLS).hasValue(1);

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-listened", "4711"))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class);

        assertThat(Models.CountingListener.CALLS).hasValue(1);
    }

    @Test
    void theExistingInstanceIdIsGivenOnlyToACallerWhoMayReadIt() {
        ProcessInstance first = runtime.startProcessInstanceByKey("order-intake", "4711");
        engine.getProcessEngineConfiguration().setAuthorizationEnabled(true);
        for (String user : List.of("mallory", "alice")) {
            grant(user, Resources.PROCESS_DEFINITION, "order-intake", Permissions.CREATE_INSTANCE);
            grant(user, Resources.PROCESS_INSTANCE, "*", Permissions.CREATE);
        }
        grant("alice", Resources.PROCESS_INSTANCE, first.getId(), Permissions.READ);
        try {
            engine.getIdentityService().setAuthenticatedUserId("mallory");
            assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-intake", "4711"))
                    .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                    .hasMessageEndingWith("a process instance the caller may not read holds the key")
                    .extracting(e -> ((DuplicateProcessInstanceException) e).getExistingProcessInstanceId())
                    .isNull();
            engine.getIdentityService().setAuthenticatedUserId("alice");
            assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-intake", "4711"))
                    .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                    .extracting(e -> ((DuplicateProcessInstanceException) e).getExistingProcessInstanceId())
                    .isEqualTo(first.getId());
        } finally {
            engine.getIdentityService().clearAuthentication();
            engine.getProcessEngineConfiguration().setAuthorizationEnabled(false);
        }
    }

    private void grant(String user, Resources resource, String resourceId, Permissions permission) {
        Authorization authorization =
                engine.getAuthorizationService().createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
        authorization.setUserId(user);
        authorization.setResource(resource);
        authorization.setResourceId(resourceId);
        authorization.addPermission(permission);
        engine.getAuthorizationService().saveAuthorization(authorization);
    }

    @Test
    void definitionsDeployedBeforeTheEngineRestartAreGuardedAfterIt() {
        // a new engine on the same database loads the deployed definition through the parse listener again
        String url = Engines.h2Url();
        try (OpenEngine first = Engines.open(Engines.plugin(StartRule.of("order-*", REJECT)), c -> c.setJdbcUrl(url))) {
            Engines.deploy(first.engine(), Models.waiting("order-intake"));
            first.engine().getRuntimeService().startProcessInstanceByKey("order-intake", "4711");
        }
        try (OpenEngine second =
                Engines.open(Engines.plugin(StartRule.of("order-*", REJECT)), c -> c.setJdbcUrl(url))) {
            assertThatThrownBy(
                            () -> second.engine().getRuntimeService().startProcessInstanceByKey("order-intake", "4711"))
                    .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
        }
    }
}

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

import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.RETURN_EXISTING;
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
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstanceWithVariables;

/** Return-existing mode: a duplicate start through the API returns the instance that holds the business key. */
class ReturnExistingModeTest {

    private OpenEngine open;
    private ProcessEngine engine;
    private RuntimeService runtime;

    @BeforeEach
    void startEngine() {
        open = Engines.open(Engines.plugin(StartRule.of("order-*", RETURN_EXISTING)));
        engine = open.engine();
        runtime = engine.getRuntimeService();
        Engines.deploy(
                engine,
                Models.waiting("order-intake"),
                Models.startedByMessage("order-by-message"),
                Models.callingWithBusinessKey("parent", "order-intake"),
                Models.startingFromADelegate("starter"));
    }

    @AfterEach
    void closeEngine() {
        open.close();
    }

    @Test
    void aSecondStartReturnsTheRunningInstanceWithItsVariables() {
        ProcessInstance first = runtime.startProcessInstanceByKey("order-intake", "4711", Map.of("amount", 10));
        assertThat(first).isNotInstanceOf(ExistingProcessInstance.class);

        ProcessInstance second = runtime.startProcessInstanceByKey("order-intake", "4711", Map.of("amount", 20));

        assertThat(second).isInstanceOf(ExistingProcessInstance.class);
        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(second.getProcessInstanceId()).isEqualTo(first.getId());
        assertThat(second.getBusinessKey()).isEqualTo("4711");
        assertThat(second.getProcessDefinitionId()).isEqualTo(first.getProcessDefinitionId());
        assertThat(second.getProcessDefinitionKey()).isEqualTo("order-intake");
        assertThat(second.getRootProcessInstanceId()).isEqualTo(first.getId());
        assertThat(second.getTenantId()).isNull();
        assertThat(second.getCaseInstanceId()).isNull();
        assertThat(second.isEnded()).isFalse();
        assertThat(second.isSuspended()).isFalse();
        // the variables of the existing instance: the second start's variables were not applied
        assertThat(((ProcessInstanceWithVariables) second).getVariables()).containsExactly(Map.entry("amount", 10));
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceBusinessKey("4711")
                        .count())
                .isEqualTo(1);
        assertThat(second.toString()).contains(first.getId()).contains("ended=false");
    }

    @Test
    void theInstantiationBuilderAndTheStartFormReturnTheExistingInstanceToo() {
        ProcessInstance first = runtime.startProcessInstanceByKey("order-intake", "4711");
        String definitionId = first.getProcessDefinitionId();

        ProcessInstanceWithVariables byBuilder = runtime.createProcessInstanceById(definitionId)
                .businessKey("4711")
                .startBeforeActivity(Models.TASK)
                .executeWithVariablesInReturn();
        ProcessInstance byForm = engine.getFormService().submitStartForm(definitionId, "4711", Map.of());

        assertThat(List.of(byBuilder, byForm))
                .allSatisfy(existing -> assertThat(existing)
                        .isInstanceOf(ExistingProcessInstance.class)
                        .extracting(ProcessInstance::getId)
                        .isEqualTo(first.getId()));
    }

    @Test
    void aSuspendedInstanceIsReturnedAsSuspended() {
        ProcessInstance first = runtime.startProcessInstanceByKey("order-intake", "4711");
        runtime.suspendProcessInstanceById(first.getId());

        ProcessInstance second = runtime.startProcessInstanceByKey("order-intake", "4711");

        assertThat(second.isSuspended()).isTrue();
    }

    @Test
    void startsThatCannotReturnAnInstanceAreRejected() {
        ProcessInstance first = runtime.startProcessInstanceByKey("order-by-message", "4711");

        // message correlation returns a correlation result, not an instance
        assertThatThrownBy(() -> runtime.startProcessInstanceByMessage("order-received", "4711"))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                .extracting(e -> ((DuplicateProcessInstanceException) e).getExistingProcessInstanceId())
                .isEqualTo(first.getId());

        runtime.startProcessInstanceByKey("order-intake", "4712");
        // a call activity runs inside the parent's start command, which cannot continue
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("parent", "4712"))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
        // so does a delegate that starts the process
        assertThatThrownBy(() ->
                        runtime.startProcessInstanceByKey("starter", Map.of("otherKey", "order-intake", "key", "4712")))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("order-intake")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aCallerWhoMayNotReadTheExistingInstanceGetsTheDuplicateException() {
        ProcessInstance first = runtime.startProcessInstanceByKey("order-intake", "4711");
        engine.getProcessEngineConfiguration().setAuthorizationEnabled(true);
        grant("mallory", Resources.PROCESS_DEFINITION, "order-intake", Permissions.CREATE_INSTANCE);
        grant("mallory", Resources.PROCESS_INSTANCE, "*", Permissions.CREATE);
        engine.getIdentityService().setAuthenticatedUserId("mallory");
        try {
            // the id of an instance the caller may not read is not disclosed
            assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-intake", "4711"))
                    .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                    .hasMessage("Duplicate start of process definition 'order-intake' with business key '4711' (no"
                            + " tenant): a process instance the caller may not read holds the key")
                    .extracting(e -> ((DuplicateProcessInstanceException) e).getExistingProcessInstanceId())
                    .isNull();

            // with read permission the same caller receives the instance
            engine.getIdentityService().clearAuthentication();
            grant("mallory", Resources.PROCESS_INSTANCE, first.getId(), Permissions.READ);
            engine.getIdentityService().setAuthenticatedUserId("mallory");
            assertThat(runtime.startProcessInstanceByKey("order-intake", "4711").getId())
                    .isEqualTo(first.getId());
        } finally {
            engine.getIdentityService().clearAuthentication();
            engine.getProcessEngineConfiguration().setAuthorizationEnabled(false);
        }
    }

    @Test
    void aCallerWhoMayReadTheInstanceButNotItsVariablesGetsTheDuplicateException() {
        ProcessInstance first = runtime.startProcessInstanceByKey("order-intake", "4711", Map.of("amount", 10));
        engine.getProcessEngineConfiguration().setAuthorizationEnabled(true);
        ((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                .setEnforceSpecificVariablePermission(true);
        grant("trudy", Resources.PROCESS_DEFINITION, "order-intake", Permissions.CREATE_INSTANCE);
        grant("trudy", Resources.PROCESS_INSTANCE, "*", Permissions.CREATE);
        grant("trudy", Resources.PROCESS_INSTANCE, first.getId(), Permissions.READ);
        engine.getIdentityService().setAuthenticatedUserId("trudy");
        try {
            // the instance is readable, so its id is given; its variables are not, so it is not returned
            assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-intake", "4711"))
                    .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                    .extracting(e -> ((DuplicateProcessInstanceException) e).getExistingProcessInstanceId())
                    .isEqualTo(first.getId());
        } finally {
            engine.getIdentityService().clearAuthentication();
            engine.getProcessEngineConfiguration().setAuthorizationEnabled(false);
            ((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                    .setEnforceSpecificVariablePermission(false);
        }
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceBusinessKey("4711")
                        .count())
                .isEqualTo(1);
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
}

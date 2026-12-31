/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/**
 * Every delegate inside a real embedded engine against the real Keycloak: the results become process variables
 * named {@code <resultPrefix><Name>}, unknown local variables are ignored, credential names are refused.
 */
class EngineDelegateTest extends AbstractEngineTest {

    private static final String USER = "morgan";

    @BeforeEach
    void cleanRealm() {
        KeycloakServer.deleteUser(USER);
        KeycloakServer.clearMails();
    }

    @Test
    void runsEveryOperationAsADelegate() {
        deploy("onboarding-delegate");

        ProcessInstance instance = start(
                "onboarding-delegate",
                Map.of("username", USER, "email", "morgan@example.org", "groups", "/employees/engineering"));

        String id = (String) historic(instance, "keycloakUserId");
        assertThat(id).isNotBlank();
        assertThat(endedActivities(instance))
                .contains("deleteUser", "deleteAgain", "alreadyDeleted", "gone")
                .doesNotContain("unexpected");
        assertThat(historic(instance, "keycloakGroupCount")).isEqualTo(1);
        assertThat(historic(instance, "realmRolesUserId")).isEqualTo(id);
        assertThat(historic(instance, "realmRolesRoleCount")).isEqualTo(1);
        assertThat(historic(instance, "clientRolesRoleCount")).isEqualTo(1);
        assertThat(historic(instance, "foundFound")).isEqualTo(true);
        assertThat(historic(instance, "foundUserId")).isEqualTo(id);
        assertThat(historic(instance, "foundUsername")).isEqualTo(USER);
        assertThat(historic(instance, "foundEmail")).isEqualTo("morgan@example.org");
        assertThat(historic(instance, "foundEnabled")).isEqualTo(true);
        assertThat(historic(instance, "foundEmailVerified")).isEqualTo(false);
        assertThat((String) historic(instance, "foundUserJson")).contains("\"username\":\"morgan\"");
        assertThat(historic(instance, "errorCode")).isEqualTo("KEYCLOAK_NOT_FOUND");
        assertThat(KeycloakServer.mails()).hasSize(1);
        assertThat(KeycloakServer.user(USER)).isNull();
    }

    @Test
    void aFindWithoutMatchSetsOnlyFoundFalse() {
        BpmnModelInstance model = Bpmn.createExecutableProcess("findNothing")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("find")
                .operatonClass("io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserFindDelegate")
                .operatonInputParameter("email", "nobody@example.org")
                .operatonInputParameter("loopCounter", "unrelated local variable")
                .endEvent()
                .done();
        engine.manageDeployment(engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("findNothing.bpmn", model)
                .deploy());

        ProcessInstance instance = start("findNothing", Map.of());

        assertThat(historic(instance, "keycloakFound")).isEqualTo(false);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableNameLike("keycloak%")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aDelegateRefusesACredentialLocalVariable() {
        BpmnModelInstance model = Bpmn.createExecutableProcess("tokenLocal")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("find")
                .operatonClass("io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserFindDelegate")
                .operatonInputParameter("username", USER)
                .operatonInputParameter("token", "s3cr3t-value")
                .endEvent()
                .done();
        engine.manageDeployment(engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("tokenLocal.bpmn", model)
                .deploy());

        assertThatThrownBy(() -> start("tokenLocal", Map.of()))
                .hasMessageContaining("keycloak-admin-user-find: parameter 'token' is not accepted")
                .hasMessageNotContaining("s3cr3t-value");
    }
}

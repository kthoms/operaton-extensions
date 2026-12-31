/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The connectors inside a real embedded engine against the real Keycloak: an onboarding and an offboarding
 * process that use every {@code keycloak-admin-*} connector id, a modelled BPMN error, and failures that reach
 * the engine as failed jobs.
 */
class EngineConnectorTest extends AbstractEngineTest {

    private static final String USER = "lin";

    @BeforeEach
    void cleanRealm() {
        KeycloakServer.deleteUser(USER);
        KeycloakServer.clearMails();
    }

    private static Map<String, Object> onboardingVariables() {
        return Map.of(
                "username",
                USER,
                "email",
                "lin@example.org",
                "firstName",
                "Lin",
                "lastName",
                "Chen",
                "department",
                "Engineering");
    }

    @Test
    void onboardsAndOffboardsAUserThroughEveryConnector() {
        deploy("onboarding-connector", "offboarding-connector");

        ProcessInstance onboarding = start("onboarding-connector", onboardingVariables());

        Map<String, Object> user = KeycloakServer.user(USER);
        String id = (String) user.get("id");
        assertThat(endedActivities(onboarding)).endsWith("findUser", "onboarded");
        assertThat(historic(onboarding, "userId")).isEqualTo(id);
        assertThat(historic(onboarding, "groupCount")).isEqualTo(2);
        assertThat(historic(onboarding, "realmRoleCount")).isEqualTo(2);
        assertThat(historic(onboarding, "clientRoleCount")).isEqualTo(2);
        assertThat(historic(onboarding, "found")).isEqualTo(true);
        assertThat(historic(onboarding, "foundUserId")).isEqualTo(id);
        assertThat(historic(onboarding, "foundEnabled")).isEqualTo(true);
        assertThat(user.get("attributes")).isEqualTo(Map.of("department", List.of("Engineering")));
        assertThat(KeycloakServer.groupPaths(id)).containsExactly("/contractors", "/employees/engineering");
        assertThat(KeycloakServer.realmRoles(id)).contains("auditor", "employee");
        assertThat(KeycloakServer.clientRoles(id, "hr-portal")).containsExactly("editor", "viewer");
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(KeycloakServer.mails())
                        .singleElement()
                        .satisfies(mail -> assertThat(mail.get("To").toString()).contains("lin@example.org")));

        ProcessInstance offboarding =
                start("offboarding-connector", Map.of("username", USER, "leavingDate", "2027-01-31"));

        assertThat(endedActivities(offboarding)).endsWith("deleteUser", "offboarded");
        assertThat(historic(offboarding, "userId")).isEqualTo(id);
        assertThat(historic(offboarding, "deletedUserId")).isEqualTo(id);
        assertThat(KeycloakServer.user(USER)).isNull();
    }

    @Test
    void offboardingStepsChangeKeycloakBeforeTheDelete() {
        deploy("onboarding-connector");
        start("onboarding-connector", onboardingVariables());
        String id = (String) KeycloakServer.user(USER).get("id");
        deployConnectorTask(
                "update",
                "keycloak-admin-user-update",
                false,
                Map.of("username", "${username}", "attributes", "{\"leavingDate\": [\"2027-01-31\"]}"));
        deployConnectorTask("disable", "keycloak-admin-user-disable", false, Map.of("userId", "${userId}"));
        deployConnectorTask(
                "removeGroups",
                "keycloak-admin-user-groups-remove",
                false,
                Map.of("userId", "${userId}", "groups", "/contractors"));

        start("update", Map.of("username", USER));
        start("disable", Map.of("userId", id));
        start("removeGroups", Map.of("userId", id));

        Map<String, Object> user = KeycloakServer.user(USER);
        assertThat(user).containsEntry("enabled", false);
        assertThat(user.get("attributes"))
                .isEqualTo(Map.of("department", List.of("Engineering"), "leavingDate", List.of("2027-01-31")));
        assertThat(KeycloakServer.groupPaths(id)).containsExactly("/employees/engineering");
    }

    @Test
    void anExistingUserIsRoutedThroughTheErrorBoundaryEvent() {
        deploy("onboarding-connector");
        start("onboarding-connector", onboardingVariables());

        ProcessInstance second = start("onboarding-connector", onboardingVariables());

        assertThat(endedActivities(second)).containsExactly("start", "createUser", "userExists", "duplicate");
        assertThat((String) historic(second, "conflictMessage"))
                .contains("POST /users in realm 'operaton-test'")
                .contains("HTTP 409: User exists with same")
                .doesNotContain(USER);
    }

    @Test
    void aForbiddenCallFailsTheJobWithAnIncident() {
        deployConnectorTask(
                "forbidden",
                "keycloak-admin-user-create",
                true,
                Map.of("connection", "readonly", "username", USER, "bpmnErrorOn", "CONFLICT,BAD_REQUEST,NOT_FOUND"));
        ProcessInstance instance = start("forbidden", Map.of());
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        engine.getManagementService().setJobRetries(job.getId(), 1);

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("(connection 'readonly') failed with HTTP 403");

        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentMessage())
                .contains("Keycloak POST /users in realm 'operaton-test' (connection 'readonly') failed with HTTP 403")
                .doesNotContain(USER);
        assertThat(KeycloakServer.user(USER)).isNull();
    }

    @Test
    void anUnknownParameterFailsTheCallWithTheKnownNames() {
        deployConnectorTask("typo", "keycloak-admin-user-find", false, Map.of("usrname", USER));

        assertThatThrownBy(() -> start("typo", Map.of()))
                .hasMessageContaining("keycloak-admin-user-find: unknown parameter 'usrname'; known parameters:"
                        + " [bpmnErrorOn, connection, email, username]");
    }

    @Test
    void aCredentialParameterIsRefusedWithoutEchoingItsValue() {
        deployConnectorTask(
                "secret", "keycloak-admin-user-find", false, Map.of("username", USER, "client_secret", "hunter2"));

        assertThatThrownBy(() -> start("secret", Map.of()))
                .hasMessageContaining("keycloak-admin-user-find: parameter 'client_secret' is not accepted")
                .hasMessageNotContaining("hunter2");
    }

    @Test
    void anUnknownConnectionIsRefused() {
        deployConnectorTask(
                "unknown", "keycloak-admin-user-find", false, Map.of("connection", "elsewhere", "username", USER));

        assertThatThrownBy(() -> start("unknown", Map.of()))
                .hasMessageContaining(
                        "Unknown Keycloak connection in parameter 'connection'; configured: [staff," + " readonly]");
    }

    @Test
    void anUnknownBpmnErrorKindIsRefused() {
        deployConnectorTask(
                "kind", "keycloak-admin-user-find", false, Map.of("username", USER, "bpmnErrorOn", "FORBIDDEN"));

        assertThatThrownBy(() -> start("kind", Map.of()))
                .hasMessageContaining("keycloak-admin-user-find: parameter 'bpmnErrorOn' has an unknown value;"
                        + " allowed: [BAD_REQUEST, CONFLICT, NOT_FOUND]");
    }
}

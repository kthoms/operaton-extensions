/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.keycloakadmin.internal.KeycloakAdminAction;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Every operation against a real Keycloak ({@link KeycloakServer}), called the way the connectors call it, with
 * the effect checked through Keycloak's own Admin REST API as the bootstrap administrator.
 */
class KeycloakAdminActionTest {

    private static final String USER = "ada";
    private static KeycloakAdminRegistry registry;

    @BeforeAll
    static void registry() {
        registry = new KeycloakAdminRegistry(
                Map.of("staff", KeycloakServer.connection(), "readonly", KeycloakServer.readonlyConnection()),
                "staff",
                2000,
                Sleeper.real(),
                Clock.systemUTC());
    }

    @BeforeEach
    void cleanRealm() {
        KeycloakServer.deleteUser(USER);
        KeycloakServer.deleteUser("grace");
    }

    private static Map<String, Object> run(KeycloakAdminAction action, Object... keyValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            parameters.put((String) keyValues[i], keyValues[i + 1]);
        }
        return action.execute(registry, parameters, true);
    }

    private static String createAda() {
        return (String) run(
                        KeycloakAdminAction.USER_CREATE,
                        "username",
                        USER,
                        "email",
                        "ada@example.org",
                        "firstName",
                        "Ada",
                        "lastName",
                        "Lovelace")
                .get("userId");
    }

    @Test
    @SuppressWarnings("unchecked")
    void createsAUserWithEveryField() {
        Map<String, Object> result = run(
                KeycloakAdminAction.USER_CREATE,
                "username",
                USER,
                "email",
                "ada@example.org",
                "firstName",
                "Ada",
                "lastName",
                "Lovelace",
                "emailVerified",
                "true",
                "attributes",
                Map.of("department", "R&D", "costCenters", List.of("4711", "4712")),
                "requiredActions",
                "UPDATE_PASSWORD, VERIFY_EMAIL");

        Map<String, Object> user = KeycloakServer.user(USER);
        assertThat(result).containsOnlyKeys("userId").containsEntry("userId", user.get("id"));
        assertThat(user)
                .containsEntry("email", "ada@example.org")
                .containsEntry("firstName", "Ada")
                .containsEntry("lastName", "Lovelace")
                .containsEntry("enabled", true)
                .containsEntry("emailVerified", true);
        assertThat(user.get("attributes"))
                .isEqualTo(Map.of("department", List.of("R&D"), "costCenters", List.of("4711", "4712")));
        assertThat((List<Object>) user.get("requiredActions"))
                .containsExactlyInAnyOrder("UPDATE_PASSWORD", "VERIFY_EMAIL");
    }

    @Test
    void createDefaultsToEnabledAndUnverified() {
        run(KeycloakAdminAction.USER_CREATE, "username", USER);

        assertThat(KeycloakServer.user(USER)).containsEntry("enabled", true).containsEntry("emailVerified", false);
    }

    @Test
    void anExistingUsernameIsAConflictThatBpmnErrorOnSelects() {
        createAda();

        assertThatThrownBy(() -> run(KeycloakAdminAction.USER_CREATE, "username", USER))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("POST /users in realm 'operaton-test'")
                .hasMessageContaining("HTTP 409: User exists with same username")
                .satisfies(e ->
                        assertThat(((KeycloakAdminApiException) e).errorKind()).isEqualTo("CONFLICT"));
        assertThatThrownBy(() -> run(KeycloakAdminAction.USER_CREATE, "username", USER, "bpmnErrorOn", "CONFLICT"))
                .isInstanceOf(BpmnError.class)
                .satisfies(e -> assertThat(((BpmnError) e).getErrorCode()).isEqualTo("KEYCLOAK_CONFLICT"));
    }

    @Test
    void findsAUserByUsernameAndByEmail() {
        String id = createAda();

        Map<String, Object> byName = run(KeycloakAdminAction.USER_FIND, "username", USER);
        Map<String, Object> byEmail = run(KeycloakAdminAction.USER_FIND, "email", "ADA@example.org");

        for (Map<String, Object> found : List.of(byName, byEmail)) {
            assertThat(found)
                    .containsEntry("found", true)
                    .containsEntry("userId", id)
                    .containsEntry("username", USER)
                    .containsEntry("email", "ada@example.org")
                    .containsEntry("firstName", "Ada")
                    .containsEntry("lastName", "Lovelace")
                    .containsEntry("enabled", true)
                    .containsEntry("emailVerified", false);
            assertThat((String) found.get("userJson")).contains("\"id\":\"" + id + "\"");
        }
    }

    @Test
    void findIsExactAndAnswersNotFoundWithFoundFalseOnly() {
        createAda();

        assertThat(run(KeycloakAdminAction.USER_FIND, "username", "ad")).containsExactly(Map.entry("found", false));
        assertThat(run(KeycloakAdminAction.USER_FIND, "email", "nobody@example.org"))
                .containsExactly(Map.entry("found", false));
    }

    @Test
    void findNeedsExactlyOneCriterion() {
        assertThatThrownBy(() -> run(KeycloakAdminAction.USER_FIND, "username", USER, "email", "ada@example.org"))
                .hasMessage("keycloak-admin-user-find: give exactly one of 'username' and 'email'");
        assertThatThrownBy(() -> run(KeycloakAdminAction.USER_FIND))
                .hasMessage("keycloak-admin-user-find: give exactly one of 'username' and 'email'");
    }

    @Test
    void updatesFieldsAndMergesAttributes() {
        createAda();
        run(KeycloakAdminAction.USER_UPDATE, "username", USER, "attributes", Map.of("a", "1", "b", "2"));

        Map<String, Object> result = run(
                KeycloakAdminAction.USER_UPDATE,
                "username",
                USER,
                "email",
                "countess@example.org",
                "lastName",
                "King",
                "emailVerified",
                true,
                "attributes",
                "{\"b\": [], \"c\": [\"3\", \"4\"]}",
                "requiredActions",
                List.of("CONFIGURE_TOTP"));

        Map<String, Object> user = KeycloakServer.user(USER);
        assertThat(result).containsExactly(Map.entry("userId", user.get("id")));
        assertThat(user)
                .containsEntry("email", "countess@example.org")
                .containsEntry("firstName", "Ada")
                .containsEntry("lastName", "King")
                .containsEntry("emailVerified", true);
        assertThat(user.get("attributes")).isEqualTo(Map.of("a", List.of("1"), "c", List.of("3", "4")));
        assertThat(user.get("requiredActions")).isEqualTo(List.of("CONFIGURE_TOTP"));
    }

    @Test
    void updateWithoutChangesFails() {
        String id = createAda();

        assertThatThrownBy(() -> run(KeycloakAdminAction.USER_UPDATE, "userId", id))
                .hasMessageStartingWith("keycloak-admin-user-update: nothing to update");
    }

    @Test
    void disablesAndReenablesAUser() {
        String id = createAda();

        assertThat(run(KeycloakAdminAction.USER_DISABLE, "userId", id)).containsExactly(Map.entry("userId", id));
        assertThat(KeycloakServer.user(USER))
                .containsEntry("enabled", false)
                .containsEntry("firstName", "Ada")
                .containsEntry("email", "ada@example.org");

        run(KeycloakAdminAction.USER_UPDATE, "userId", id, "enabled", "true");
        assertThat(KeycloakServer.user(USER)).containsEntry("enabled", true);
    }

    @Test
    void deletesAUserAndAnUnknownUserIsNotFound() {
        String id = createAda();

        assertThat(run(KeycloakAdminAction.USER_DELETE, "username", USER)).containsExactly(Map.entry("userId", id));
        assertThat(KeycloakServer.user(USER)).isNull();

        assertThatThrownBy(() -> run(KeycloakAdminAction.USER_DELETE, "userId", id))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("DELETE /users/{id} in realm 'operaton-test'")
                .hasMessageContaining("failed with HTTP 404");
        assertThatThrownBy(() -> run(KeycloakAdminAction.USER_DELETE, "username", USER, "bpmnErrorOn", "not-found"))
                .isInstanceOf(BpmnError.class)
                .hasMessage("keycloak-admin-user-delete: no user with the given username in realm 'operaton-test'")
                .satisfies(e -> assertThat(((BpmnError) e).getErrorCode()).isEqualTo("KEYCLOAK_NOT_FOUND"));
    }

    @Test
    void addsAndRemovesGroupsByPathAndById() {
        String id = createAda();

        Map<String, Object> added =
                run(KeycloakAdminAction.USER_GROUPS_ADD, "userId", id, "groups", "/employees/engineering,/contractors");
        assertThat(added).containsEntry("userId", id).containsEntry("groupCount", 2);
        assertThat(KeycloakServer.groupPaths(id)).containsExactly("/contractors", "/employees/engineering");

        String contractorsId = groupId("/contractors");
        Map<String, Object> removed =
                run(KeycloakAdminAction.USER_GROUPS_REMOVE, "username", USER, "groups", List.of(contractorsId));
        assertThat(removed).containsEntry("userId", id).containsEntry("groupCount", 1);
        assertThat(KeycloakServer.groupPaths(id)).containsExactly("/employees/engineering");
    }

    private static String groupId(String path) {
        KeycloakAdminClient.Call call = registry.connection("staff").call();
        return (String) call.get("/group-by-path" + path, Map.of(), "GET /group-by-path/{path}")
                .object("group")
                .get("id");
    }

    @Test
    void anUnknownGroupIsNotFound() {
        String id = createAda();

        assertThatThrownBy(() -> run(KeycloakAdminAction.USER_GROUPS_ADD, "userId", id, "groups", "/nope"))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("GET /group-by-path/{path}")
                .satisfies(e ->
                        assertThat(((KeycloakAdminApiException) e).errorKind()).isEqualTo("NOT_FOUND"));
        assertThat(KeycloakServer.groupPaths(id)).isEmpty();
    }

    @Test
    void assignsAndRemovesRealmRoles() {
        String id = createAda();

        assertThat(run(KeycloakAdminAction.USER_REALM_ROLES_ADD, "userId", id, "roles", "employee, auditor"))
                .containsEntry("roleCount", 2);
        assertThat(KeycloakServer.realmRoles(id)).contains("auditor", "employee");

        run(KeycloakAdminAction.USER_REALM_ROLES_REMOVE, "userId", id, "roles", "auditor");
        assertThat(KeycloakServer.realmRoles(id)).contains("employee").doesNotContain("auditor");
    }

    @Test
    void anUnknownRealmRoleIsNotFound() {
        String id = createAda();

        assertThatThrownBy(() -> run(
                        KeycloakAdminAction.USER_REALM_ROLES_ADD,
                        "userId",
                        id,
                        "roles",
                        "nope",
                        "bpmnErrorOn",
                        "NOT_FOUND"))
                .isInstanceOf(BpmnError.class)
                .hasMessageContaining("GET /roles/{name}")
                .satisfies(e -> assertThat(((BpmnError) e).getErrorCode()).isEqualTo("KEYCLOAK_NOT_FOUND"));
    }

    @Test
    void assignsAndRemovesClientRoles() {
        String id = createAda();

        assertThat(run(
                        KeycloakAdminAction.USER_CLIENT_ROLES_ADD,
                        "username",
                        USER,
                        "client",
                        "hr-portal",
                        "roles",
                        List.of("viewer", "editor")))
                .containsEntry("userId", id)
                .containsEntry("roleCount", 2);
        assertThat(KeycloakServer.clientRoles(id, "hr-portal")).containsExactly("editor", "viewer");

        run(KeycloakAdminAction.USER_CLIENT_ROLES_REMOVE, "userId", id, "client", "hr-portal", "roles", "editor");
        assertThat(KeycloakServer.clientRoles(id, "hr-portal")).containsExactly("viewer");
    }

    @Test
    void anUnknownClientIsNotFound() {
        String id = createAda();

        assertThatThrownBy(() -> run(
                        KeycloakAdminAction.USER_CLIENT_ROLES_ADD, "userId", id, "client", "nope", "roles", "viewer"))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessage("keycloak-admin-user-client-roles-add: no client with the given 'client' in realm"
                        + " 'operaton-test'");
    }

    @Test
    void sendsTheExecuteActionsEmail() {
        KeycloakServer.clearMails();
        String id = createAda();

        Map<String, Object> result = run(
                KeycloakAdminAction.USER_EXECUTE_ACTIONS_EMAIL,
                "userId",
                id,
                "actions",
                List.of("VERIFY_EMAIL", "UPDATE_PASSWORD"),
                "lifespan",
                3600,
                "client",
                "hr-portal",
                "redirectUri",
                "http://localhost:8080/welcome");

        assertThat(result).containsExactly(Map.entry("userId", id));
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(KeycloakServer.mails())
                        .singleElement()
                        .satisfies(mail -> assertThat(mail.get("To").toString()).contains("ada@example.org")));
    }

    @Test
    void theActionsEmailOfAUserWithoutEmailIsABadRequest() {
        run(KeycloakAdminAction.USER_CREATE, "username", USER);

        assertThatThrownBy(() -> run(
                        KeycloakAdminAction.USER_EXECUTE_ACTIONS_EMAIL,
                        "username",
                        USER,
                        "actions",
                        "UPDATE_PASSWORD",
                        "bpmnErrorOn",
                        "BAD_REQUEST"))
                .isInstanceOf(BpmnError.class)
                .hasMessageContaining("PUT /users/{id}/execute-actions-email")
                .hasMessageContaining("HTTP 400")
                .satisfies(e -> assertThat(((BpmnError) e).getErrorCode()).isEqualTo("KEYCLOAK_BAD_REQUEST"));
    }

    @Test
    void aRedirectUriNeedsAClient() {
        assertThatThrownBy(() -> run(
                        KeycloakAdminAction.USER_EXECUTE_ACTIONS_EMAIL,
                        "userId",
                        "x",
                        "actions",
                        "UPDATE_PASSWORD",
                        "redirectUri",
                        "http://localhost:8080/"))
                .hasMessageStartingWith(
                        "keycloak-admin-user-execute-actions-email: parameter 'redirectUri' needs" + " 'client'");
    }

    @Test
    void logsOutAllSessionsOfAUser() {
        String id = KeycloakServer.createUser("grace", "grace@example.org", "grace-password");
        KeycloakServer.login("grace", "grace-password");
        KeycloakServer.login("grace", "grace-password");
        assertThat(KeycloakServer.sessions(id)).isEqualTo(2);

        assertThat(run(KeycloakAdminAction.USER_LOGOUT, "username", "grace")).containsExactly(Map.entry("userId", id));

        assertThat(KeycloakServer.sessions(id)).isZero();
    }

    @Test
    void aServiceAccountWithoutTheRoleIsForbiddenAndNeverABpmnError() {
        assertThatThrownBy(() -> run(
                        KeycloakAdminAction.USER_CREATE,
                        "connection",
                        "readonly",
                        "username",
                        USER,
                        "bpmnErrorOn",
                        "BAD_REQUEST,NOT_FOUND,CONFLICT"))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining(
                        "Keycloak POST /users in realm 'operaton-test' (connection 'readonly') failed with"
                                + " HTTP 403")
                .hasMessageContaining("lacks a realm-management role");
        assertThat(KeycloakServer.user(USER)).isNull();
    }

    @Test
    void aWrongClientSecretFailsTheTokenRequestWithoutEchoingIt() {
        KeycloakAdminConnectionConfig wrong = KeycloakServer.connection();
        wrong.setClientSecret("not-the-secret");
        KeycloakAdminRegistry broken = new KeycloakAdminRegistry(Map.of("broken", wrong), null);

        assertThatThrownBy(() -> KeycloakAdminAction.USER_FIND.execute(broken, Map.of("username", USER), true))
                .isInstanceOf(KeycloakAdminException.class)
                .isNotInstanceOf(KeycloakAdminApiException.class)
                .hasMessageStartingWith(
                        "Keycloak connection 'broken': the token request to realm 'operaton-test' was refused with HTTP")
                .hasMessageContaining("check server-url, auth-realm, client-id and client-secret")
                .hasMessageNotContaining("not-the-secret");
    }

    @Test
    void theTokenIsRequestedOnceAndReused() {
        KeycloakAdminRegistry fresh = new KeycloakAdminRegistry(Map.of("staff", KeycloakServer.connection()), null);
        KeycloakAdminClient client = fresh.connection(null);

        for (int i = 0; i < 3; i++) {
            KeycloakAdminAction.USER_FIND.execute(fresh, Map.of("username", "nobody-" + i), true);
        }

        assertThat(client.tokenRequests()).isEqualTo(1);
    }

    @Test
    void anUnknownUsernameIsNotFound() {
        assertThatThrownBy(() -> run(KeycloakAdminAction.USER_LOGOUT, "username", "nobody"))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessage("keycloak-admin-user-logout: no user with the given username in realm 'operaton-test'")
                .satisfies(e ->
                        assertThat(((KeycloakAdminApiException) e).getStatus()).isEqualTo(404));
    }

    @Test
    void aUserIsSelectedByExactlyOneOfUserIdAndUsername() {
        assertThatThrownBy(() -> run(KeycloakAdminAction.USER_LOGOUT))
                .hasMessage("keycloak-admin-user-logout: give exactly one of 'userId' and 'username'");
        assertThatThrownBy(() -> run(KeycloakAdminAction.USER_LOGOUT, "userId", "x", "username", "y"))
                .hasMessage("keycloak-admin-user-logout: give exactly one of 'userId' and 'username'");
    }
}

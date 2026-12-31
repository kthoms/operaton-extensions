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
    /** An ordinary user whose name carries the service-account prefix. */
    private static final String LOOKALIKE = "service-account-lookalike";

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
        KeycloakServer.deleteUser(LOOKALIKE);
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
                // the service-account check reads the user first, so an unknown id fails before the DELETE
                .hasMessageContaining("GET /users/{id} in realm 'operaton-test'")
                .hasMessageContaining("failed with HTTP 404");
        assertThatThrownBy(() -> run(KeycloakAdminAction.USER_DELETE, "username", USER, "bpmnErrorOn", "not-found"))
                .isInstanceOf(BpmnError.class)
                .hasMessage("keycloak-admin-user-delete: no user with the given username in realm 'operaton-test'")
                .satisfies(e -> assertThat(((BpmnError) e).getErrorCode()).isEqualTo("KEYCLOAK_NOT_FOUND"));
    }

    @Test
    void addsAndRemovesGroupsByPathAndById() {
        String id = createAda();

        Map<String, Object> added = run(
                KeycloakAdminAction.USER_GROUPS_ADD,
                "userId",
                id,
                "groups",
                List.of("/employees/engineering", "/contractors"));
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

        assertThat(run(KeycloakAdminAction.USER_REALM_ROLES_ADD, "userId", id, "roles", List.of("employee", "auditor")))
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

    // --- hostile input (SEC-4): values never change the structure of a URL ----------------------------

    private static final List<String> HOSTILE = List.of("a/../b", "x?exact=false&max=100", "%2e%2e", "ö&=");

    private static void assertNotFound(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(KeycloakAdminApiException.class)
                .satisfies(e ->
                        assertThat(((KeycloakAdminApiException) e).getStatus()).isEqualTo(404));
    }

    @Test
    void hostileValuesAreOnlyEverNames() {
        String bystander = KeycloakServer.createUser("grace", "grace@example.org", "grace-password");
        String id = createAda();
        Map<String, Object> graceBefore = KeycloakServer.user("grace");
        Map<String, Object> adaBefore = KeycloakServer.user(USER);

        for (String hostile : HOSTILE) {
            // a hostile user name finds nobody and selects nobody
            assertThat(run(KeycloakAdminAction.USER_FIND, "username", hostile))
                    .containsExactly(Map.entry("found", false));
            assertThat(run(KeycloakAdminAction.USER_FIND, "email", hostile)).containsExactly(Map.entry("found", false));
            assertNotFound(() -> run(KeycloakAdminAction.USER_DELETE, "username", hostile));
            assertNotFound(() -> run(KeycloakAdminAction.USER_DISABLE, "username", hostile));
            // a hostile user id is an unknown user
            assertNotFound(() -> run(KeycloakAdminAction.USER_DELETE, "userId", hostile));
            assertNotFound(() -> run(KeycloakAdminAction.USER_DISABLE, "userId", hostile));
            assertNotFound(() -> run(KeycloakAdminAction.USER_LOGOUT, "userId", hostile));
            assertNotFound(() -> run(KeycloakAdminAction.USER_UPDATE, "userId", hostile, "firstName", "x"));
            // a hostile group id, role name and client
            assertNotFound(() -> run(KeycloakAdminAction.USER_GROUPS_ADD, "userId", bystander, "groups", hostile));
            assertNotFound(() -> run(KeycloakAdminAction.USER_GROUPS_REMOVE, "userId", bystander, "groups", hostile));
            assertNotFound(() -> run(KeycloakAdminAction.USER_REALM_ROLES_ADD, "userId", bystander, "roles", hostile));
            assertNotFound(
                    () -> run(KeycloakAdminAction.USER_REALM_ROLES_REMOVE, "userId", bystander, "roles", hostile));
            assertNotFound(() -> run(
                    KeycloakAdminAction.USER_CLIENT_ROLES_ADD,
                    "userId",
                    bystander,
                    "client",
                    hostile,
                    "roles",
                    "viewer"));
            assertNotFound(() -> run(
                    KeycloakAdminAction.USER_CLIENT_ROLES_ADD,
                    "userId",
                    bystander,
                    "client",
                    "hr-portal",
                    "roles",
                    hostile));
            // as a group path: a segment of a path, or refused when it is a dot segment
            assertThatThrownBy(() ->
                            run(KeycloakAdminAction.USER_GROUPS_ADD, "userId", bystander, "groups", "/" + hostile))
                    .isInstanceOfAny(KeycloakAdminApiException.class, KeycloakAdminException.class);
        }

        assertThat(KeycloakServer.user("grace")).isEqualTo(graceBefore);
        assertThat(KeycloakServer.user(USER)).isEqualTo(adaBefore);
        assertThat(KeycloakServer.groupPaths(bystander)).isEmpty();
        assertThat(KeycloakServer.groupPaths(id)).isEmpty();
        assertThat(KeycloakServer.realmRoles(bystander)).doesNotContain("employee", "auditor");
    }

    @Test
    void aGroupPathWithADotSegmentIsRefusedBeforeAnyRequest() {
        String id = createAda();
        KeycloakAdminRegistry fresh = new KeycloakAdminRegistry(Map.of("staff", KeycloakServer.connection()), null);
        KeycloakAdminClient client = fresh.connection(null);

        for (String path :
                List.of("/employees/../contractors", "/employees/./engineering", "/..", "/employees/engineering/..")) {
            assertThatThrownBy(() -> KeycloakAdminAction.USER_GROUPS_ADD.execute(
                            fresh, Map.of("userId", id, "groups", path), true))
                    .isInstanceOf(KeycloakAdminException.class)
                    .isNotInstanceOf(KeycloakAdminApiException.class)
                    .hasMessageContaining("'groups' must be 1 to 255 characters");
        }

        assertThat(client.tokenRequests()).isZero(); // no request reached Keycloak, not even the token request
        assertThat(KeycloakServer.groupPaths(id)).isEmpty();
    }

    @Test
    void dotSegmentsAsIdsRoleNamesAndClientsAreRefusedBeforeAnyRequestAndNothingChanges() {
        String bystander = KeycloakServer.createUser("grace", "grace@example.org", "grace-password");
        String id = createAda();
        Map<String, Object> graceBefore = KeycloakServer.user("grace");
        KeycloakAdminRegistry fresh = new KeycloakAdminRegistry(Map.of("staff", KeycloakServer.connection()), null);
        KeycloakAdminClient client = fresh.connection(null);

        for (String dots : List.of(".", "..")) {
            // groups-remove with userId ".." would be DELETE /groups/{groupId}, delete would delete the realm
            for (KeycloakAdminAction action : KeycloakAdminAction.values()) {
                Map<String, Object> parameters = new HashMap<>();
                parameters.put("userId", dots);
                parameters.put("groups", "/employees/engineering");
                parameters.put("roles", "employee");
                parameters.put("client", "hr-portal");
                parameters.put("actions", "UPDATE_PASSWORD");
                if (action == KeycloakAdminAction.USER_CREATE || action == KeycloakAdminAction.USER_FIND) {
                    continue; // they take no user id
                }
                assertThatThrownBy(() -> action.execute(fresh, parameters, false))
                        .as(action.id())
                        .isInstanceOf(KeycloakAdminException.class)
                        .isNotInstanceOf(KeycloakAdminApiException.class)
                        .hasMessageContaining("'userId' must be 1 to 255 characters");
            }
            assertThatThrownBy(() -> run(KeycloakAdminAction.USER_REALM_ROLES_ADD, "userId", id, "roles", dots))
                    .isInstanceOf(KeycloakAdminException.class)
                    .isNotInstanceOf(KeycloakAdminApiException.class);
            assertThatThrownBy(() -> run(
                            KeycloakAdminAction.USER_CLIENT_ROLES_ADD,
                            "userId",
                            id,
                            "client",
                            "hr-portal",
                            "roles",
                            List.of("viewer", dots)))
                    .isInstanceOf(KeycloakAdminException.class)
                    .isNotInstanceOf(KeycloakAdminApiException.class);
            assertThatThrownBy(() -> run(
                            KeycloakAdminAction.USER_CLIENT_ROLES_ADD, "userId", id, "client", dots, "roles", "viewer"))
                    .isInstanceOf(KeycloakAdminException.class)
                    .isNotInstanceOf(KeycloakAdminApiException.class);
        }

        assertThat(client.tokenRequests()).isZero();
        assertThat(KeycloakServer.user("grace")).isEqualTo(graceBefore);
        assertThat(KeycloakServer.user(USER)).isNotNull();
        assertThat(KeycloakServer.groupPaths(bystander)).isEmpty();
        assertThat(KeycloakServer.clientRoles(id, "hr-portal")).isEmpty();
        // the realm still answers: a ".." that had been resolved as a dot segment would have deleted it
        assertThat(run(KeycloakAdminAction.USER_FIND, "username", USER)).containsEntry("found", true);
    }

    // --- commas are part of a name (SEC-1) ------------------------------------------------------------

    @Test
    void aCommaInAGroupOrRoleTextNeverAddsAnEntry() {
        String id = createAda();

        // one text is one name: "/employees/engineering,/contractors" is no group, so nothing is added
        assertThatThrownBy(() -> run(
                        KeycloakAdminAction.USER_GROUPS_ADD,
                        "userId",
                        id,
                        "groups",
                        "/employees/engineering,/contractors"))
                .isInstanceOf(KeycloakAdminApiException.class);
        assertThatThrownBy(() ->
                        run(KeycloakAdminAction.USER_GROUPS_ADD, "userId", id, "groups", "/employees,/contractors"))
                .isInstanceOf(KeycloakAdminApiException.class);
        assertThatThrownBy(
                        () -> run(KeycloakAdminAction.USER_REALM_ROLES_ADD, "userId", id, "roles", "employee,auditor"))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("GET /roles/{name}");
        assertThatThrownBy(() -> run(
                        KeycloakAdminAction.USER_CLIENT_ROLES_ADD,
                        "userId",
                        id,
                        "client",
                        "hr-portal",
                        "roles",
                        "viewer,editor"))
                .isInstanceOf(KeycloakAdminApiException.class);

        assertThat(KeycloakServer.groupPaths(id)).isEmpty();
        assertThat(KeycloakServer.realmRoles(id)).doesNotContain("employee", "auditor");
        assertThat(KeycloakServer.clientRoles(id, "hr-portal")).isEmpty();
    }

    @Test
    void aListOrAJsonArrayAddsSeveralEntries() {
        String id = createAda();

        run(
                KeycloakAdminAction.USER_GROUPS_ADD,
                "userId",
                id,
                "groups",
                "[\"/employees/engineering\", \"/contractors\"]");

        assertThat(KeycloakServer.groupPaths(id)).containsExactly("/contractors", "/employees/engineering");
    }

    // --- connection policy: allowed-roles, allowed-group-paths, allow-email-verified ---------------

    private static KeycloakAdminRegistry registryOf(KeycloakAdminConnectionConfig config) {
        return new KeycloakAdminRegistry(Map.of("policy", config), null);
    }

    @Test
    void onlyAllowedRolesCanBeAddedOrRemovedAndAClientRoleEntryNamesItsClient() {
        String id = createAda();
        KeycloakAdminConnectionConfig config = KeycloakServer.connection();
        config.setAllowedRoles(List.of("employee", "hr-portal/viewer"));
        KeycloakAdminRegistry restricted = registryOf(config);
        KeycloakAdminClient client = restricted.connection(null);

        assertThatThrownBy(() -> KeycloakAdminAction.USER_REALM_ROLES_ADD.execute(
                        restricted, Map.of("userId", id, "roles", List.of("employee", "auditor")), true))
                .isInstanceOf(KeycloakAdminException.class)
                .isNotInstanceOf(KeycloakAdminApiException.class)
                .hasMessage("keycloak-admin-user-realm-roles-add: a role in parameter 'roles' is not in the"
                        + " connection's allowed-roles");
        assertThatThrownBy(() -> KeycloakAdminAction.USER_CLIENT_ROLES_REMOVE.execute(
                        restricted, Map.of("userId", id, "client", "hr-portal", "roles", "editor"), true))
                .hasMessageContaining("allowed-roles");
        // the client role entry "hr-portal/viewer" is no realm role "viewer", and the realm role entry
        // "employee" is no client role "employee"
        assertThatThrownBy(() -> KeycloakAdminAction.USER_REALM_ROLES_ADD.execute(
                        restricted, Map.of("userId", id, "roles", "viewer"), true))
                .hasMessageContaining("allowed-roles");
        assertThatThrownBy(() -> KeycloakAdminAction.USER_CLIENT_ROLES_ADD.execute(
                        restricted, Map.of("userId", id, "client", "hr-portal", "roles", "employee"), true))
                .hasMessageContaining("allowed-roles (a client role is listed as <clientId>/<roleName>)");
        assertThat(client.tokenRequests()).isZero();

        KeycloakAdminAction.USER_REALM_ROLES_ADD.execute(restricted, Map.of("userId", id, "roles", "employee"), true);
        KeycloakAdminAction.USER_CLIENT_ROLES_ADD.execute(
                restricted, Map.of("userId", id, "client", "hr-portal", "roles", "viewer"), true);
        assertThat(KeycloakServer.realmRoles(id)).contains("employee").doesNotContain("auditor");
        assertThat(KeycloakServer.clientRoles(id, "hr-portal")).containsExactly("viewer");
    }

    @Test
    void onlyAllowedGroupPathsCanBeUsedAndIdsAreRefusedWhileTheListIsSet() {
        String id = createAda();
        String contractorsId = groupId("/contractors");
        KeycloakAdminConnectionConfig config = KeycloakServer.connection();
        config.setAllowedGroupPaths(List.of("/contractors"));
        KeycloakAdminRegistry restricted = registryOf(config);
        KeycloakAdminClient client = restricted.connection(null);

        for (Object groups : List.of(
                "/employees/engineering",
                "/employees/engineering,/contractors",
                List.of("/contractors", "/employees"),
                List.of(contractorsId))) {
            assertThatThrownBy(() -> KeycloakAdminAction.USER_GROUPS_ADD.execute(
                            restricted, Map.of("userId", id, "groups", groups), true))
                    .isInstanceOf(KeycloakAdminException.class)
                    .isNotInstanceOf(KeycloakAdminApiException.class)
                    .hasMessageContaining("allowed-group-paths");
        }
        assertThat(client.tokenRequests()).isZero();

        KeycloakAdminAction.USER_GROUPS_ADD.execute(restricted, Map.of("userId", id, "groups", "/contractors"), true);
        assertThat(KeycloakServer.groupPaths(id)).containsExactly("/contractors");
    }

    @Test
    void emptyAllowListsRefuseEveryRoleAndGroupChangeBeforeAnyRequest() {
        String id = createAda();
        KeycloakAdminConnectionConfig config = KeycloakServer.connection();
        config.setAllowedRoles(List.of());
        config.setAllowedGroupPaths(List.of());
        KeycloakAdminRegistry closed = registryOf(config);
        KeycloakAdminClient client = closed.connection(null);

        for (KeycloakAdminAction action : List.of(
                KeycloakAdminAction.USER_REALM_ROLES_ADD,
                KeycloakAdminAction.USER_REALM_ROLES_REMOVE,
                KeycloakAdminAction.USER_CLIENT_ROLES_ADD,
                KeycloakAdminAction.USER_CLIENT_ROLES_REMOVE)) {
            assertThatThrownBy(() -> action.execute(
                            closed, Map.of("userId", id, "client", "hr-portal", "roles", "viewer"), false))
                    .as(action.id())
                    .isInstanceOf(KeycloakAdminException.class)
                    .isNotInstanceOf(KeycloakAdminApiException.class)
                    .hasMessageStartingWith(action.id() + ": the connection's allowed-roles is empty, which refuses"
                            + " every role change");
        }
        for (KeycloakAdminAction action :
                List.of(KeycloakAdminAction.USER_GROUPS_ADD, KeycloakAdminAction.USER_GROUPS_REMOVE)) {
            assertThatThrownBy(() -> action.execute(closed, Map.of("userId", id, "groups", "/contractors"), true))
                    .as(action.id())
                    .isInstanceOf(KeycloakAdminException.class)
                    .isNotInstanceOf(KeycloakAdminApiException.class)
                    .hasMessageStartingWith(action.id() + ": the connection's allowed-group-paths is empty, which"
                            + " refuses every group membership change");
        }

        assertThat(client.tokenRequests()).isZero();
        assertThat(KeycloakServer.groupPaths(id)).isEmpty();
        assertThat(KeycloakServer.clientRoles(id, "hr-portal")).isEmpty();
        // the other operations do not need the lists
        assertThat(KeycloakAdminAction.USER_FIND.execute(closed, Map.of("username", USER), true))
                .containsEntry("userId", id);
    }

    @Test
    void everyOperationOnAnExistingUserRefusesAServiceAccountUserAndChangesNothing() {
        Map<String, Object> before = KeycloakServer.serviceAccountUser(KeycloakServer.READONLY_CLIENT_ID);
        // the evidence the check relies on: Keycloak names the user after its client. Keycloak 26.8 does not put
        // serviceAccountClientId into GET /users/{id} (only into realm exports), so the name is what identifies it
        // there, and Keycloak refuses to rename a service-account user (username is read-only for it)
        assertThat(before).containsEntry("username", "service-account-" + KeycloakServer.READONLY_CLIENT_ID);
        String serviceAccountId = (String) before.get("id");
        List<String> rolesBefore = KeycloakServer.realmRoles(serviceAccountId);
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("userId", serviceAccountId);
        parameters.put("groups", "/contractors");
        parameters.put("roles", "auditor");
        parameters.put("client", "hr-portal");
        parameters.put("actions", "UPDATE_PASSWORD");
        parameters.put("firstName", "Mallory");

        for (KeycloakAdminAction action : KeycloakAdminAction.values()) {
            if (action == KeycloakAdminAction.USER_CREATE || action == KeycloakAdminAction.USER_FIND) {
                continue; // they act on no existing user
            }
            Map<String, Object> call = new HashMap<>(parameters);
            if (action == KeycloakAdminAction.USER_CLIENT_ROLES_ADD
                    || action == KeycloakAdminAction.USER_CLIENT_ROLES_REMOVE) {
                call.put("roles", "viewer");
            }
            assertThatThrownBy(() -> action.execute(registry, call, false))
                    .as(action.id())
                    .isInstanceOf(KeycloakAdminException.class)
                    .isNotInstanceOf(KeycloakAdminApiException.class)
                    .hasMessage(action.id() + ": the user is the service-account user of a client in realm"
                            + " 'operaton-test'; operations on existing users refuse service-account users");
        }

        // found by username, it is refused the same way
        assertThatThrownBy(() -> run(
                        KeycloakAdminAction.USER_DISABLE,
                        "username",
                        "service-account-" + KeycloakServer.READONLY_CLIENT_ID))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageEndingWith("operations on existing users refuse service-account users");

        Map<String, Object> after = KeycloakServer.serviceAccountUser(KeycloakServer.READONLY_CLIENT_ID);
        assertThat(after).isEqualTo(before);
        assertThat(KeycloakServer.realmRoles(serviceAccountId)).isEqualTo(rolesBefore);
        assertThat(KeycloakServer.groupPaths(serviceAccountId)).isEmpty();
        assertThat(KeycloakServer.clientRoles(serviceAccountId, "hr-portal")).isEmpty();
    }

    @Test
    void anOrdinaryUserNamedWithTheServiceAccountPrefixIsRefusedToo() {
        // Keycloak lets an administrator create such a user; the connector cannot tell it from a service account
        KeycloakServer.createUser(LOOKALIKE, "lookalike@example.org", "lookalike-password");

        assertThatThrownBy(() -> run(KeycloakAdminAction.USER_DISABLE, "username", LOOKALIKE))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageEndingWith("operations on existing users refuse service-account users");
        assertThat(KeycloakServer.user(LOOKALIKE)).containsEntry("enabled", true);
    }

    @Test
    void emailVerifiedTrueNeedsTheConnectionToAllowIt() {
        KeycloakAdminConnectionConfig config = KeycloakServer.connection();
        config.setAllowEmailVerified(false);
        KeycloakAdminRegistry strict = registryOf(config);

        assertThatThrownBy(() -> KeycloakAdminAction.USER_CREATE.execute(
                        strict, Map.of("username", USER, "emailVerified", "true"), true))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageContaining("allow-email-verified");
        assertThat(KeycloakServer.user(USER)).isNull();

        KeycloakAdminAction.USER_CREATE.execute(strict, Map.of("username", USER, "emailVerified", false), true);
        KeycloakAdminAction.USER_CREATE.execute(strict, Map.of("username", "grace"), true);
        assertThat(KeycloakServer.user(USER)).containsEntry("emailVerified", false);
        assertThatThrownBy(() -> KeycloakAdminAction.USER_UPDATE.execute(
                        strict, Map.of("username", USER, "emailVerified", true), true))
                .hasMessageContaining("allow-email-verified");
        assertThat(KeycloakServer.user(USER)).containsEntry("emailVerified", false);
        // clearing the flag is never refused
        KeycloakAdminAction.USER_UPDATE.execute(strict, Map.of("username", USER, "emailVerified", false), true);
    }

    @Test
    void theActionsEmailLifespanIsCappedAtSevenDays() {
        String id = createAda();

        assertThatThrownBy(() -> run(
                        KeycloakAdminAction.USER_EXECUTE_ACTIONS_EMAIL,
                        "userId",
                        id,
                        "actions",
                        "UPDATE_PASSWORD",
                        "lifespan",
                        604_801))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessage("keycloak-admin-user-execute-actions-email: parameter 'lifespan' must be between 1 and"
                        + " 604800");
        assertThat(run(
                        KeycloakAdminAction.USER_EXECUTE_ACTIONS_EMAIL,
                        "userId",
                        id,
                        "actions",
                        "UPDATE_PASSWORD",
                        "lifespan",
                        604_800))
                .containsEntry("userId", id);
    }

    // --- update: empty text clears, null leaves unchanged (TEST-9) ------------------------------------

    @Test
    void anEmptyTextClearsAFieldAndNullLeavesItUnchanged() {
        String id = createAda();
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("userId", id);
        parameters.put("firstName", ""); // clears
        parameters.put("lastName", null); // leaves "Lovelace"
        // "email" is absent: leaves "ada@example.org"
        parameters.put("enabled", false);

        KeycloakAdminAction.USER_UPDATE.execute(registry, parameters, true);

        Map<String, Object> user = KeycloakServer.user(USER);
        assertThat(String.valueOf(user.getOrDefault("firstName", ""))).isEmpty();
        assertThat(user)
                .containsEntry("lastName", "Lovelace")
                .containsEntry("email", "ada@example.org")
                .containsEntry("enabled", false);

        parameters.clear();
        parameters.put("userId", id);
        parameters.put("firstName", null);
        parameters.put("lastName", "   "); // blank is empty: clears
        KeycloakAdminAction.USER_UPDATE.execute(registry, parameters, true);

        user = KeycloakServer.user(USER);
        assertThat(String.valueOf(user.getOrDefault("lastName", ""))).isEmpty();
        assertThat(user).containsEntry("email", "ada@example.org");
    }

    @Test
    void anUpdateWithOnlyNullsHasNothingToUpdate() {
        String id = createAda();
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("userId", id);
        parameters.put("firstName", null);
        parameters.put("email", null);

        assertThatThrownBy(() -> KeycloakAdminAction.USER_UPDATE.execute(registry, parameters, true))
                .hasMessageStartingWith("keycloak-admin-user-update: nothing to update");
    }

    // --- fix pass --------------------------------------------------------------------------------------

    @Test
    void anIdThatAddressesAnotherResourceOfTheAdminApiChangesNothing() {
        Map<String, Object> profileBefore = KeycloakServer.userProfile();

        for (KeycloakAdminAction action : List.of(
                KeycloakAdminAction.USER_UPDATE, KeycloakAdminAction.USER_DISABLE, KeycloakAdminAction.USER_LOGOUT)) {
            assertThatThrownBy(() -> {
                        if (action == KeycloakAdminAction.USER_UPDATE) {
                            run(action, "userId", "profile", "firstName", "Mallory");
                        } else {
                            run(action, "userId", "profile");
                        }
                    })
                    .as(action.id())
                    .isInstanceOf(KeycloakAdminException.class)
                    .hasMessageContaining("did not answer the user with the requested id");
        }
        assertThat(KeycloakServer.userProfile()).isEqualTo(profileBefore);
    }

    @Test
    void createRefusesTheServiceAccountPrefixAndCreatesNothing() {
        for (String name : List.of("service-account-newclient", "Service-Account-NewClient")) {
            assertThatThrownBy(() -> run(KeycloakAdminAction.USER_CREATE, "username", name))
                    .as(name)
                    .isInstanceOf(KeycloakAdminException.class)
                    .isNotInstanceOf(KeycloakAdminApiException.class)
                    .hasMessageContaining("is reserved for the service-account users");
            assertThat(KeycloakServer.user(name.toLowerCase(java.util.Locale.ROOT)))
                    .isNull();
        }
    }

    @Test
    void anEmailChangeResetsEmailVerifiedUnlessTheCallSaysOtherwise() {
        createAda();
        run(KeycloakAdminAction.USER_UPDATE, "username", USER, "emailVerified", true);
        assertThat(KeycloakServer.user(USER)).containsEntry("emailVerified", true);

        // the same address again: the flag stays
        run(KeycloakAdminAction.USER_UPDATE, "username", USER, "email", "ada@example.org");
        assertThat(KeycloakServer.user(USER)).containsEntry("emailVerified", true);

        // another address, flag not given: reset (also on this connection, which allows emailVerified=true)
        run(KeycloakAdminAction.USER_UPDATE, "username", USER, "email", "ada2@example.org");
        assertThat(KeycloakServer.user(USER))
                .containsEntry("email", "ada2@example.org")
                .containsEntry("emailVerified", false);

        // another address with the flag given: the call's value wins
        run(KeycloakAdminAction.USER_UPDATE, "username", USER, "email", "ada3@example.org", "emailVerified", true);
        assertThat(KeycloakServer.user(USER)).containsEntry("emailVerified", true);

        // another field only: the flag stays
        run(KeycloakAdminAction.USER_UPDATE, "username", USER, "lastName", "King");
        assertThat(KeycloakServer.user(USER)).containsEntry("emailVerified", true);
    }

    @Test
    void anEmailChangeOnAStrictConnectionLeavesTheFlagFalseAndTheVerifiedTrueIsStillRefused() {
        createAda();
        run(KeycloakAdminAction.USER_UPDATE, "username", USER, "emailVerified", true);
        KeycloakAdminConnectionConfig config = KeycloakServer.connection();
        config.setAllowEmailVerified(false);
        KeycloakAdminRegistry strict = registryOf(config);

        KeycloakAdminAction.USER_UPDATE.execute(strict, Map.of("username", USER, "email", "ada4@example.org"), true);
        assertThat(KeycloakServer.user(USER))
                .containsEntry("email", "ada4@example.org")
                .containsEntry("emailVerified", false);
        assertThatThrownBy(() -> KeycloakAdminAction.USER_UPDATE.execute(
                        strict, Map.of("username", USER, "email", "ada5@example.org", "emailVerified", true), true))
                .hasMessageContaining("allow-email-verified");
        assertThat(KeycloakServer.user(USER)).containsEntry("email", "ada4@example.org");
    }
}

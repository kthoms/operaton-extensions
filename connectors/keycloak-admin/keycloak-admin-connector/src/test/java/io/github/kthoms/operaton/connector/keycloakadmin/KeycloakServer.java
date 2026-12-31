/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/**
 * One real Keycloak and one Mailpit (the realm's SMTP server) for every test class of the module, started on
 * first use and removed by Testcontainers when the JVM ends. The realm {@code operaton-test} comes from {@code
 * keycloak/operaton-test-realm.json}: the confidential client {@code operaton-provisioning} whose service account
 * holds the realm-management roles the connector needs, the client {@code operaton-readonly} that may only view
 * users, the groups {@code /employees}, {@code /employees/engineering} and {@code /contractors}, the realm roles
 * {@code employee} and {@code auditor}, and the public client {@code hr-portal} with the client roles {@code
 * viewer} and {@code editor}. The secrets are throwaway test values.
 *
 * <p>The helpers read and change the realm as the bootstrap administrator, independently of the connector, so
 * that a test checks the connector's effect against Keycloak itself.
 */
final class KeycloakServer {

    /** The Keycloak line the tests verify the Admin REST API calls against. */
    static final String IMAGE = "quay.io/keycloak/keycloak:26.8.1";

    static final String MAILPIT_IMAGE = "axllent/mailpit:v1.27";
    static final String REALM = "operaton-test";
    static final String CLIENT_ID = "operaton-provisioning";
    static final String CLIENT_SECRET = "provisioning-secret";
    static final String READONLY_CLIENT_ID = "operaton-readonly";
    static final String READONLY_CLIENT_SECRET = "readonly-secret";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static GenericContainer<?> keycloak;
    private static GenericContainer<?> mailpit;

    private KeycloakServer() {}

    static synchronized void start() {
        if (keycloak != null) {
            return;
        }
        Network network = Network.newNetwork();
        mailpit = new GenericContainer<>(MAILPIT_IMAGE)
                .withNetwork(network)
                .withNetworkAliases("mailpit")
                .withExposedPorts(8025)
                .waitingFor(Wait.forHttp("/api/v1/messages").forPort(8025));
        mailpit.start();
        keycloak = new GenericContainer<>(IMAGE)
                .withNetwork(network)
                .withExposedPorts(8080)
                .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
                .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")
                .withCopyFileToContainer(
                        MountableFile.forClasspathResource("keycloak/operaton-test-realm.json"),
                        "/opt/keycloak/data/import/operaton-test-realm.json")
                // dev-mem: the realm lives in memory; the tmpfs keeps the server's remaining files off the disk
                .withTmpFs(Map.of("/opt/keycloak/data/tmp", "rw,mode=1777"))
                .withCommand("start-dev", "--import-realm", "--db=dev-mem")
                .waitingFor(Wait.forHttp("/realms/" + REALM).forPort(8080).withStartupTimeout(Duration.ofMinutes(3)));
        keycloak.start();
        enableUnmanagedAttributes();
    }

    /** The base URL of the Keycloak server, for example {@code http://localhost:32771}. */
    static String url() {
        start();
        return "http://" + keycloak.getHost() + ":" + keycloak.getMappedPort(8080);
    }

    /** The Mailpit API base, {@code http://<host>:<port>/api/v1}. */
    static String mailpitApi() {
        start();
        return "http://" + mailpit.getHost() + ":" + mailpit.getMappedPort(8025) + "/api/v1";
    }

    /** A connection to the test realm with the provisioning client. */
    static KeycloakAdminConnectionConfig connection() {
        KeycloakAdminConnectionConfig config = new KeycloakAdminConnectionConfig();
        config.setServerUrl(url());
        config.setRealm(REALM);
        config.setClientId(CLIENT_ID);
        config.setClientSecret(CLIENT_SECRET);
        // the tests set emailVerified=true; the default (refused) is tested with a connection of its own
        config.setAllowEmailVerified(true);
        // the tests grant every role and group of the test realm; the default (refused) and named lists are tested
        // with connections of their own
        config.setAllowedRoles(List.of(KeycloakAdminConnectionConfig.ALLOW_ALL));
        config.setAllowedGroupPaths(List.of(KeycloakAdminConnectionConfig.ALLOW_ALL));
        return config;
    }

    /** A connection whose service account may only view users. */
    static KeycloakAdminConnectionConfig readonlyConnection() {
        KeycloakAdminConnectionConfig config = connection();
        config.setClientId(READONLY_CLIENT_ID);
        config.setClientSecret(READONLY_CLIENT_SECRET);
        return config;
    }

    // --- administrator helpers ---------------------------------------------------------------------

    /**
     * Keycloak 24 and newer drop attributes that the user profile does not declare; the tests write free
     * attributes, so the realm allows unmanaged attributes, as a realm that uses them must.
     */
    private static void enableUnmanagedAttributes() {
        Map<String, Object> profile = object(admin("GET", "/users/profile", null));
        profile.put("unmanagedAttributePolicy", "ENABLED");
        admin("PUT", "/users/profile", profile);
    }

    /** The user with exactly this user name, or {@code null}. */
    static Map<String, Object> user(String username) {
        List<Map<String, Object>> users =
                list(admin("GET", "/users?exact=true&briefRepresentation=false&username=" + encode(username), null));
        return users.isEmpty() ? null : users.get(0);
    }

    /** Deletes the user with this user name if it exists, so every test starts from a known realm. */
    static void deleteUser(String username) {
        Map<String, Object> user = user(username);
        if (user != null) {
            admin("DELETE", "/users/" + user.get("id"), null);
        }
    }

    /** Creates a user with a password (so it can log in) and returns its id. */
    static String createUser(String username, String email, String password) {
        Map<String, Object> rep = Map.of(
                "username",
                username,
                "email",
                email,
                "firstName",
                "Test",
                "lastName",
                "User",
                "enabled",
                true,
                "emailVerified",
                true,
                "credentials",
                List.of(Map.of("type", "password", "value", password, "temporary", false)));
        admin("POST", "/users", rep);
        return (String) user(username).get("id");
    }

    /** The realm's user-profile configuration, which {@code GET /users/profile} answers. */
    static Map<String, Object> userProfile() {
        return object(admin("GET", "/users/profile", null));
    }

    /** The service-account user of client {@code clientId}, as {@code GET /users/{id}} represents it. */
    static Map<String, Object> serviceAccountUser(String clientId) {
        String client = (String) list(admin("GET", "/clients?clientId=" + encode(clientId), null))
                .get(0)
                .get("id");
        String userId = (String) object(admin("GET", "/clients/" + client + "/service-account-user", null))
                .get("id");
        return object(admin("GET", "/users/" + userId, null));
    }

    /** The paths of the user's groups. */
    static List<String> groupPaths(String userId) {
        return list(admin("GET", "/users/" + userId + "/groups", null)).stream()
                .map(group -> (String) group.get("path"))
                .sorted()
                .toList();
    }

    /** The names of the realm roles mapped directly to the user. */
    static List<String> realmRoles(String userId) {
        return list(admin("GET", "/users/" + userId + "/role-mappings/realm", null)).stream()
                .map(role -> (String) role.get("name"))
                .sorted()
                .toList();
    }

    /** The names of the roles of client {@code clientId} mapped directly to the user. */
    static List<String> clientRoles(String userId, String clientId) {
        String client = (String) list(admin("GET", "/clients?clientId=" + encode(clientId), null))
                .get(0)
                .get("id");
        return list(admin("GET", "/users/" + userId + "/role-mappings/clients/" + client, null)).stream()
                .map(role -> (String) role.get("name"))
                .sorted()
                .toList();
    }

    /** The number of sessions of the user. */
    static int sessions(String userId) {
        return list(admin("GET", "/users/" + userId + "/sessions", null)).size();
    }

    /** Logs the user in with the password grant of {@code hr-portal}, which opens a user session. */
    static void login(String username, String password) {
        String form = "grant_type=password&client_id=hr-portal&username=" + encode(username) + "&password="
                + encode(password);
        HttpResponse<String> response =
                send(HttpRequest.newBuilder(URI.create(url() + "/realms/" + REALM + "/protocol/openid-connect/token"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(form))
                        .build());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("login of the test user failed with HTTP " + response.statusCode());
        }
    }

    /** The recipients of every message Mailpit received, newest first, with their subjects. */
    static List<Map<String, Object>> mails() {
        HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create(mailpitApi() + "/messages"))
                .GET()
                .build());
        Map<String, Object> answer = object(response.body());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> messages = (List<Map<String, Object>>) answer.get("messages");
        return messages;
    }

    /** Removes every message from Mailpit. */
    static void clearMails() {
        send(HttpRequest.newBuilder(URI.create(mailpitApi() + "/messages"))
                .DELETE()
                .build());
    }

    private static String admin(String method, String path, Object body) {
        String token = adminToken();
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url() + "/admin/realms/" + REALM + path))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json");
        try {
            if (body != null) {
                request.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
            } else {
                request.method(method, HttpRequest.BodyPublishers.noBody());
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot write the request body", e);
        }
        HttpResponse<String> response = send(request.build());
        if (response.statusCode() >= 300) {
            throw new IllegalStateException("admin " + method + " " + path + " failed with HTTP "
                    + response.statusCode() + ": " + response.body());
        }
        return response.body();
    }

    private static String adminToken() {
        HttpResponse<String> response =
                send(HttpRequest.newBuilder(URI.create(url() + "/realms/master/protocol/openid-connect/token"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                "grant_type=password&client_id=admin-cli&username=admin&password=admin"))
                        .build());
        return (String) object(response.body()).get("access_token");
    }

    private static HttpResponse<String> send(HttpRequest request) {
        try {
            return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException("request to the test containers failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }

    static Map<String, Object> object(String json) {
        try {
            return JSON.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (IOException e) {
            throw new IllegalStateException("not a JSON object", e);
        }
    }

    private static List<Map<String, Object>> list(String json) {
        try {
            return JSON.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
        } catch (IOException e) {
            throw new IllegalStateException("not a JSON array", e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}

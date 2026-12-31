/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.internal;

import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminApiException;
import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminClient;
import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminConnectionConfig;
import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminException;
import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The operations, shared by the connectors and the delegates: request parameters in, response parameters
 * out. Not API; the parameters and results are documented in the README, the requests follow the Keycloak
 * Admin REST API (https://www.keycloak.org/docs-api/latest/rest-api/index.html), sections Users, Groups,
 * Role Mapper, Roles and Clients. Every operation on an existing user first reads it with
 * {@code GET /users/{id}} and refuses a service-account user.
 */
public enum KeycloakAdminAction {

    /** POST /users; the id of the new user is the last segment of the {@code Location} header. */
    USER_CREATE(
            "keycloak-admin-user-create",
            true,
            "username",
            "email",
            "firstName",
            "lastName",
            "enabled",
            "emailVerified",
            "attributes",
            "requiredActions") {
        @Override
        Map<String, Object> run(KeycloakAdminClient.Call call, Params p) {
            Map<String, Object> user = new LinkedHashMap<>();
            String username = p.required("username");
            if (username.toLowerCase(Locale.ROOT).startsWith(SERVICE_ACCOUNT_PREFIX)) {
                throw new KeycloakAdminException(id + ": a user name starting with '" + SERVICE_ACCOUNT_PREFIX
                        + "' is reserved for the service-account users of clients; this connector creates no such user,"
                        + " because it refuses to manage them afterwards");
            }
            user.put("username", username);
            putText(user, p, "email");
            putText(user, p, "firstName");
            putText(user, p, "lastName");
            Boolean enabled = p.bool("enabled");
            user.put("enabled", enabled == null || enabled);
            Boolean verified = verifiedEmail(call, p);
            user.put("emailVerified", verified != null && verified);
            Map<String, List<String>> attributes = p.attributes("attributes");
            if (attributes != null) {
                Map<String, List<String>> kept = new LinkedHashMap<>(attributes);
                kept.values().removeIf(List::isEmpty);
                user.put("attributes", kept);
            }
            List<String> actions = requiredActions(p, "requiredActions");
            if (!actions.isEmpty()) {
                user.put("requiredActions", actions);
            }
            KeycloakAdminClient.Response created = call.post("/users", user, "POST /users", false);
            // Keycloak created the user: from here on nothing may fail the job, a retry would answer 409 (ERR-9)
            Map<String, Object> result = new LinkedHashMap<>();
            String location = created.header("Location").orElse(null);
            String userId = location == null ? null : lastSegment(location, "/users/");
            if (userId == null) {
                LOG.warn(
                        "{}: Keycloak created the user (HTTP {}) but its answer has no Location header naming the new"
                                + " user; leaving userId unset",
                        id,
                        created.status());
            } else {
                result.put("userId", userId);
            }
            return result;
        }
    },

    /** GET /users/{id}, then PUT /users/{id} with the changed representation. */
    USER_UPDATE(
            "keycloak-admin-user-update",
            false,
            "userId",
            "username",
            "email",
            "firstName",
            "lastName",
            "enabled",
            "emailVerified",
            "attributes",
            "requiredActions") {
        @Override
        Map<String, Object> run(KeycloakAdminClient.Call call, Params p) {
            Boolean verified = verifiedEmail(call, p);
            Map<String, List<String>> attributes = p.attributes("attributes");
            List<String> actions = p.has("requiredActions") ? requiredActions(p, "requiredActions") : null;
            String userId = resolveUser(call, p);
            Map<String, Object> user = readUser(call, userId);
            boolean changed = false;
            for (String field : List.of("email", "firstName", "lastName")) {
                if (p.has(field)) {
                    String value = p.string(field);
                    String text = value == null ? "" : value;
                    if (field.equals("email") && !text.equals(user.get("email")) && verified == null) {
                        // a verified flag belongs to the address it was verified for: the new address is not
                        user.put("emailVerified", false);
                    }
                    user.put(field, text);
                    changed = true;
                }
            }
            Boolean enabled = p.bool("enabled");
            if (enabled != null) {
                user.put("enabled", enabled);
                changed = true;
            }
            if (verified != null) {
                user.put("emailVerified", verified);
                changed = true;
            }
            if (attributes != null) {
                Map<String, Object> merged = new LinkedHashMap<>();
                if (user.get("attributes") instanceof Map<?, ?> existing) {
                    existing.forEach((key, value) -> merged.put(String.valueOf(key), value));
                }
                attributes.forEach((key, values) -> {
                    if (values.isEmpty()) {
                        merged.remove(key);
                    } else {
                        merged.put(key, values);
                    }
                });
                user.put("attributes", merged);
                changed = true;
            }
            if (actions != null) {
                user.put("requiredActions", actions);
                changed = true;
            }
            if (!changed) {
                throw new KeycloakAdminException(id + ": nothing to update; give at least one of email, firstName,"
                        + " lastName, enabled, emailVerified, attributes, requiredActions");
            }
            call.put("/users/" + Uris.segment(userId), Map.of(), user, "PUT /users/{id}", true);
            return userResult(userId);
        }
    },

    /** GET /users/{id}, then PUT /users/{id} with {@code enabled: false}. */
    USER_DISABLE("keycloak-admin-user-disable", false, "userId", "username") {
        @Override
        Map<String, Object> run(KeycloakAdminClient.Call call, Params p) {
            String userId = resolveUser(call, p);
            Map<String, Object> user = readUser(call, userId);
            user.put("enabled", false);
            call.put("/users/" + Uris.segment(userId), Map.of(), user, "PUT /users/{id}", true);
            return userResult(userId);
        }
    },

    /** GET /users/{id}, then DELETE /users/{id}; not repeated after an unknown outcome (a repeat would answer 404). */
    USER_DELETE("keycloak-admin-user-delete", true, "userId", "username") {
        @Override
        Map<String, Object> run(KeycloakAdminClient.Call call, Params p) {
            String userId = existingUser(call, p);
            call.delete("/users/" + Uris.segment(userId), null, "DELETE /users/{id}", false);
            return userResult(userId);
        }
    },

    /** GET /users?username=...&exact=true or GET /users?email=...&exact=true. */
    USER_FIND("keycloak-admin-user-find", false, "username", "email") {
        @Override
        Map<String, Object> run(KeycloakAdminClient.Call call, Params p) {
            String username = p.string("username");
            String email = p.string("email");
            if ((username == null) == (email == null)) {
                throw new KeycloakAdminException(id + ": give exactly one of 'username' and 'email'");
            }
            Map<String, String> query = new LinkedHashMap<>();
            query.put(username != null ? "username" : "email", username != null ? username : email);
            query.put("exact", "true");
            query.put("briefRepresentation", "false");
            query.put("max", "2");
            List<Map<String, Object>> users =
                    objects(call.get("/users", query, "GET /users").array(id + ": the users found"), "the users found");
            Map<String, Object> result = new LinkedHashMap<>();
            if (users.isEmpty()) {
                result.put("found", false);
                return result;
            }
            if (users.size() > 1) {
                throw new KeycloakAdminException(id + ": more than one user has the given "
                        + (username != null ? "username" : "email") + " in realm '" + call.realm()
                        + "' (the realm allows duplicate emails); find the user by username");
            }
            Map<String, Object> user = users.get(0);
            result.put("found", true);
            result.put("userId", required(user, "id", String.class));
            result.put("username", required(user, "username", String.class));
            result.put("email", optional(user, "email", String.class));
            result.put("firstName", optional(user, "firstName", String.class));
            result.put("lastName", optional(user, "lastName", String.class));
            result.put("enabled", required(user, "enabled", Boolean.class));
            Boolean verified = optional(user, "emailVerified", Boolean.class);
            result.put("emailVerified", verified != null && verified);
            result.put("userJson", Json.write(user));
            return result;
        }
    },

    /** PUT /users/{id}/groups/{groupId} per group; a group path is resolved with GET /group-by-path/{path}. */
    USER_GROUPS_ADD("keycloak-admin-user-groups-add", false, "userId", "username", "groups") {
        @Override
        Map<String, Object> run(KeycloakAdminClient.Call call, Params p) {
            List<String> lookups = groupLookups(call, p);
            String userId = existingUser(call, p);
            List<String> groupIds = groupIds(call, lookups);
            for (String groupId : groupIds) {
                call.put(
                        "/users/" + Uris.segment(userId) + "/groups/" + Uris.segment(groupId),
                        Map.of(),
                        null,
                        "PUT /users/{id}/groups/{groupId}",
                        true);
            }
            return countResult(userId, "groupCount", groupIds.size());
        }
    },

    /** DELETE /users/{id}/groups/{groupId} per group. */
    USER_GROUPS_REMOVE("keycloak-admin-user-groups-remove", false, "userId", "username", "groups") {
        @Override
        Map<String, Object> run(KeycloakAdminClient.Call call, Params p) {
            List<String> lookups = groupLookups(call, p);
            String userId = existingUser(call, p);
            List<String> groupIds = groupIds(call, lookups);
            for (String groupId : groupIds) {
                call.delete(
                        "/users/" + Uris.segment(userId) + "/groups/" + Uris.segment(groupId),
                        null,
                        "DELETE /users/{id}/groups/{groupId}",
                        true);
            }
            return countResult(userId, "groupCount", groupIds.size());
        }
    },

    /** POST /users/{id}/role-mappings/realm with the roles read by GET /roles/{name}. */
    USER_REALM_ROLES_ADD("keycloak-admin-user-realm-roles-add", false, "userId", "username", "roles") {
        @Override
        Map<String, Object> run(KeycloakAdminClient.Call call, Params p) {
            List<String> names = roleNames(call, p, null);
            String userId = existingUser(call, p);
            List<Map<String, Object>> roles = realmRoles(call, names);
            call.post(
                    "/users/" + Uris.segment(userId) + "/role-mappings/realm",
                    roles,
                    "POST /users/{id}/role-mappings/realm",
                    true);
            return countResult(userId, "roleCount", roles.size());
        }
    },

    /** DELETE /users/{id}/role-mappings/realm with the roles read by GET /roles/{name}. */
    USER_REALM_ROLES_REMOVE("keycloak-admin-user-realm-roles-remove", false, "userId", "username", "roles") {
        @Override
        Map<String, Object> run(KeycloakAdminClient.Call call, Params p) {
            List<String> names = roleNames(call, p, null);
            String userId = existingUser(call, p);
            List<Map<String, Object>> roles = realmRoles(call, names);
            call.delete(
                    "/users/" + Uris.segment(userId) + "/role-mappings/realm",
                    roles,
                    "DELETE /users/{id}/role-mappings/realm",
                    true);
            return countResult(userId, "roleCount", roles.size());
        }
    },

    /** POST /users/{id}/role-mappings/clients/{client} with the roles read by GET /clients/{client}/roles/{name}. */
    USER_CLIENT_ROLES_ADD("keycloak-admin-user-client-roles-add", false, "userId", "username", "client", "roles") {
        @Override
        Map<String, Object> run(KeycloakAdminClient.Call call, Params p) {
            String clientId = clientParameter(p);
            List<String> names = roleNames(call, p, clientId);
            String userId = existingUser(call, p);
            String client = resolveClient(call, clientId);
            List<Map<String, Object>> roles = clientRoles(call, names, client);
            call.post(
                    "/users/" + Uris.segment(userId) + "/role-mappings/clients/" + Uris.segment(client),
                    roles,
                    "POST /users/{id}/role-mappings/clients/{client}",
                    true);
            return countResult(userId, "roleCount", roles.size());
        }
    },

    /** DELETE /users/{id}/role-mappings/clients/{client}. */
    USER_CLIENT_ROLES_REMOVE(
            "keycloak-admin-user-client-roles-remove", false, "userId", "username", "client", "roles") {
        @Override
        Map<String, Object> run(KeycloakAdminClient.Call call, Params p) {
            String clientId = clientParameter(p);
            List<String> names = roleNames(call, p, clientId);
            String userId = existingUser(call, p);
            String client = resolveClient(call, clientId);
            List<Map<String, Object>> roles = clientRoles(call, names, client);
            call.delete(
                    "/users/" + Uris.segment(userId) + "/role-mappings/clients/" + Uris.segment(client),
                    roles,
                    "DELETE /users/{id}/role-mappings/clients/{client}",
                    true);
            return countResult(userId, "roleCount", roles.size());
        }
    },

    /** PUT /users/{id}/execute-actions-email; sends an email, so it is not repeated after an unknown outcome. */
    USER_EXECUTE_ACTIONS_EMAIL(
            "keycloak-admin-user-execute-actions-email",
            true,
            "userId",
            "username",
            "actions",
            "lifespan",
            "client",
            "redirectUri") {
        @Override
        Map<String, Object> run(KeycloakAdminClient.Call call, Params p) {
            List<String> actions = requiredActions(p, "actions");
            if (actions.isEmpty()) {
                throw new KeycloakAdminException(
                        id + ": parameter 'actions' is required (for example" + " VERIFY_EMAIL, UPDATE_PASSWORD)");
            }
            Map<String, String> query = new LinkedHashMap<>();
            Long lifespan = p.number("lifespan", 1, MAX_LIFESPAN_SECONDS);
            if (lifespan != null) {
                query.put("lifespan", Long.toString(lifespan));
            }
            String client = p.string("client");
            String redirectUri = p.string("redirectUri");
            if (redirectUri != null && client == null) {
                throw new KeycloakAdminException(id + ": parameter 'redirectUri' needs 'client', the client whose"
                        + " valid redirect URIs Keycloak checks it against");
            }
            if (client != null) {
                query.put("client_id", client);
            }
            if (redirectUri != null) {
                query.put("redirect_uri", redirectUri);
            }
            String userId = existingUser(call, p);
            call.put(
                    "/users/" + Uris.segment(userId) + "/execute-actions-email",
                    query,
                    actions,
                    "PUT /users/{id}/execute-actions-email",
                    false);
            return userResult(userId);
        }
    },

    /** POST /users/{id}/logout: removes all user sessions. */
    USER_LOGOUT("keycloak-admin-user-logout", false, "userId", "username") {
        @Override
        Map<String, Object> run(KeycloakAdminClient.Call call, Params p) {
            String userId = existingUser(call, p);
            call.post("/users/" + Uris.segment(userId) + "/logout", null, "POST /users/{id}/logout", true);
            return userResult(userId);
        }
    };

    private static final Logger LOG = LoggerFactory.getLogger(KeycloakAdminAction.class);

    /** The parameters every operation takes besides its own. */
    public static final Set<String> COMMON_PARAMETERS = Set.of("connection", "bpmnErrorOn");

    /**
     * Names that look like credentials or endpoints: those are configuration, never call input. Compared in
     * lower case.
     */
    public static final Set<String> FORBIDDEN_PARAMETERS = Set.of(
            "token",
            "accesstoken",
            "access_token",
            "password",
            "secret",
            "clientsecret",
            "client_secret",
            "clientid",
            "client_id",
            "credentials",
            "authorization",
            "apikey",
            "api_key",
            "url",
            "serverurl",
            "server_url",
            "baseurl",
            "base_url",
            "realm",
            "authrealm",
            "auth_realm");

    /** The failures {@code bpmnErrorOn} can select. */
    static final Set<String> BPMN_ERROR_KINDS = Set.of("BAD_REQUEST", "NOT_FOUND", "CONFLICT");

    /** The longest {@code lifespan} of the actions email: seven days in seconds. */
    static final long MAX_LIFESPAN_SECONDS = 604_800L;

    /** An upper bound of a user id a result holds: Keycloak's own ids have 36 characters, federated ones more. */
    public static final int LONGEST_USER_ID = 255;

    /** The user name Keycloak gives the service-account user of a client: this prefix and the client id. */
    static final String SERVICE_ACCOUNT_PREFIX = "service-account-";

    private static final Pattern ACTION = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,63}");

    final String id;
    private final boolean repeatsEffect;
    private final Set<String> parameters;

    KeycloakAdminAction(String id, boolean repeatsEffect, String... parameters) {
        this.id = id;
        this.repeatsEffect = repeatsEffect;
        this.parameters = Set.of(parameters);
    }

    /** The connector id, for example {@code keycloak-admin-user-create}. */
    public String id() {
        return id;
    }

    /**
     * Whether a repeat of the operation after Keycloak carried it out does not end where the first call ended: it
     * creates a second user (answered 409), sends a second email or answers 404 for a deleted user.
     */
    public boolean repeatsEffect() {
        return repeatsEffect;
    }

    /** The operation's own parameter names, without {@link #COMMON_PARAMETERS}. */
    public Set<String> parameters() {
        return parameters;
    }

    /** Runs the action for a connector: unknown parameter names fail the call. */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(KeycloakAdminRegistry.current(), parameters, true);
    }

    /**
     * Runs the action against {@code registry}; the connection comes from the {@code connection} parameter.
     *
     * @param strict whether parameter names outside the operation's own fail the call. The connectors are
     *     strict; a delegate reads all local variables of its task (in a multi-instance activity also the
     *     engine's {@code loopCounter}) and is not. Names that look like a credential or an endpoint fail in
     *     both: those are configuration, never call input.
     * @throws BpmnError when Keycloak answers with a failure that {@code bpmnErrorOn} selects
     * @throws KeycloakAdminException for every other failure
     */
    public Map<String, Object> execute(KeycloakAdminRegistry registry, Map<String, Object> parameters, boolean strict) {
        for (String name : parameters.keySet()) {
            if (FORBIDDEN_PARAMETERS.contains(name.toLowerCase(Locale.ROOT))) {
                throw new KeycloakAdminException(id + ": parameter '" + name + "' is not accepted: credentials,"
                        + " endpoints and the realm are configuration"
                        + " (operaton.extensions.connector.keycloak-admin.connections.<name>.*), never call input;"
                        + " select the configuration with 'connection'");
            }
            if (strict && !this.parameters.contains(name) && !COMMON_PARAMETERS.contains(name)) {
                Set<String> known = new TreeSet<>(this.parameters);
                known.addAll(COMMON_PARAMETERS);
                throw new KeycloakAdminException(id + ": unknown parameter '" + name + "'; known parameters: " + known);
            }
        }
        Params params = new Params(id, parameters);
        Set<String> bpmnErrorOn = bpmnErrorOn(params);
        KeycloakAdminClient client = registry.connection(params.string("connection"));
        try {
            return run(client.call(), params);
        } catch (KeycloakAdminApiException e) {
            if (e.errorKind() != null && bpmnErrorOn.contains(e.errorKind())) {
                throw new BpmnError(e.bpmnErrorCode(), e.getMessage(), e);
            }
            throw e;
        }
    }

    abstract Map<String, Object> run(KeycloakAdminClient.Call call, Params params);

    private Set<String> bpmnErrorOn(Params params) {
        Set<String> kinds = new LinkedHashSet<>();
        for (String kind : params.keywords("bpmnErrorOn")) {
            String normalized = kind.toUpperCase(Locale.ROOT).replace('-', '_');
            if (!BPMN_ERROR_KINDS.contains(normalized)) {
                throw new KeycloakAdminException(id + ": parameter 'bpmnErrorOn' has an unknown value; allowed: "
                        + new TreeSet<>(BPMN_ERROR_KINDS));
            }
            kinds.add(normalized);
        }
        return kinds;
    }

    // --- helpers shared by the operations ---------------------------------------------------------

    /** The user's id: {@code userId} as given, or the one user whose user name is exactly {@code username}. */
    String resolveUser(KeycloakAdminClient.Call call, Params p) {
        String userId = p.string("userId");
        String username = p.string("username");
        if ((userId == null) == (username == null)) {
            throw new KeycloakAdminException(id + ": give exactly one of 'userId' and 'username'");
        }
        if (userId != null) {
            return checkedId("userId", userId);
        }
        Map<String, String> query = new LinkedHashMap<>();
        query.put("username", username);
        query.put("exact", "true");
        query.put("briefRepresentation", "true");
        query.put("max", "2");
        List<Map<String, Object>> users =
                objects(call.get("/users", query, "GET /users").array(id + ": the users found"), "the users found");
        if (users.isEmpty()) {
            throw new KeycloakAdminApiException(
                    id + ": no user with the given username in realm '" + call.realm() + "'", 404, null);
        }
        if (users.size() > 1) {
            throw new KeycloakAdminException(
                    id + ": more than one user matches the given username exactly in realm '" + call.realm() + "'");
        }
        return checkedId("id", required(users.get(0), "id", String.class));
    }

    /**
     * The user as Keycloak represents it ({@code GET /users/{id}}), refused when it is a service-account user.
     * Every operation on an existing user reads it with this before its change, within the same call deadline.
     */
    Map<String, Object> readUser(KeycloakAdminClient.Call call, String userId) {
        Map<String, Object> user = call.get("/users/" + Uris.segment(userId), Map.of(), "GET /users/{id}")
                .object(id + ": the user");
        // an id such as "profile" or "count" addresses another resource of the Admin API: only the user itself,
        // with its id and user name, is acted on
        if (!userId.equals(user.get("id")) || !(user.get("username") instanceof String)) {
            throw new KeycloakAdminException(id + ": GET /users/{id} did not answer the user with the requested id;"
                    + " 'userId' must be the id of a user");
        }
        refuseServiceAccount(call, user);
        return user;
    }

    /** {@link #resolveUser}, then {@link #readUser} for its service-account check; returns the user's id. */
    String existingUser(KeycloakAdminClient.Call call, Params p) {
        String userId = resolveUser(call, p);
        readUser(call, userId);
        return userId;
    }

    /**
     * Fails when {@code user} is the service-account user of a client: Keycloak names it {@code
     * service-account-<clientId>} and refuses to rename it. Keycloak 26.8 does not return {@code
     * serviceAccountClientId} in {@code GET /users/{id}} (only in realm exports); the field is honoured should a
     * version return it. An ordinary user created with the prefix is refused too. Changing, disabling,
     * deleting or logging out such a user (the connection's own or another client's) breaks that client, so no
     * operation of this connector acts on one. The message names neither the user nor the client.
     */
    void refuseServiceAccount(KeycloakAdminClient.Call call, Map<String, Object> user) {
        boolean linked = user.get("serviceAccountClientId") instanceof String link && !link.isEmpty();
        boolean named = user.get("username") instanceof String name && name.startsWith(SERVICE_ACCOUNT_PREFIX);
        if (linked || named) {
            throw new KeycloakAdminException(id + ": the user is the service-account user of a client in realm '"
                    + call.realm() + "'; operations on existing users refuse service-account users");
        }
    }

    /**
     * The groups of {@code groups}, checked against the connection's {@code allowed-group-paths} without a
     * request: an encoded path ({@code /staff/engineering}) to look up, or a group id. An empty list refuses
     * every group, the single entry {@code *} allows every group. Each entry is one name taken whole, never
     * split at a comma.
     */
    List<String> groupLookups(KeycloakAdminClient.Call call, Params p) {
        List<String> groups = p.strings("groups");
        if (groups.isEmpty()) {
            throw new KeycloakAdminException(id + ": parameter 'groups' is required (group paths such as"
                    + " /staff/engineering, or group ids)");
        }
        List<String> allowed = call.allowedGroupPaths();
        if (allowed.isEmpty()) {
            throw new KeycloakAdminException(id + ": the connection's allowed-group-paths is empty, which refuses"
                    + " every group membership change; list the group paths processes may use, or set the single"
                    + " entry '*' to allow every group");
        }
        boolean allowAll = allowed.equals(List.of(KeycloakAdminConnectionConfig.ALLOW_ALL));
        List<String> lookups = new ArrayList<>();
        for (String group : groups) {
            if (!group.startsWith("/")) {
                if (!allowAll) {
                    throw new KeycloakAdminException(id + ": the connection's allowed-group-paths lists paths, so"
                            + " parameter 'groups' must hold group paths, not ids");
                }
                lookups.add(checkedId("groups", group));
                continue;
            }
            if (!allowAll && !allowed.contains(group)) {
                throw new KeycloakAdminException(
                        id + ": a group in parameter 'groups' is not in the connection's allowed-group-paths");
            }
            List<String> segments = new ArrayList<>();
            for (String segment : group.substring(1).split("/", -1)) {
                if (segment.isEmpty()) {
                    throw new KeycloakAdminException(
                            id + ": parameter 'groups' has a group path with an empty segment");
                }
                checkedSegment("groups", segment, 255);
                segments.add(Uris.segment(segment));
            }
            lookups.add("/" + String.join("/", segments));
        }
        return lookups;
    }

    /** The ids of the groups of {@link #groupLookups}: a path is looked up, an id is taken as it is. */
    List<String> groupIds(KeycloakAdminClient.Call call, List<String> lookups) {
        List<String> ids = new ArrayList<>();
        for (String lookup : lookups) {
            if (!lookup.startsWith("/")) {
                ids.add(lookup);
                continue;
            }
            Map<String, Object> found = call.get("/group-by-path" + lookup, Map.of(), "GET /group-by-path/{path}")
                    .object(id + ": the group");
            ids.add(checkedId("id", required(found, "id", String.class)));
        }
        return ids;
    }

    /** The realm roles named by {@code roles}, as Keycloak represents them. */
    List<Map<String, Object>> realmRoles(KeycloakAdminClient.Call call, List<String> names) {
        List<Map<String, Object>> roles = new ArrayList<>();
        for (String role : names) {
            roles.add(roleReference(call.get("/roles/" + Uris.segment(role), Map.of(), "GET /roles/{name}")
                    .object(id + ": the realm role")));
        }
        return roles;
    }

    /** The roles named by {@code roles} of the client with the internal id {@code client}. */
    List<Map<String, Object>> clientRoles(KeycloakAdminClient.Call call, List<String> names, String client) {
        List<Map<String, Object>> roles = new ArrayList<>();
        for (String role : names) {
            roles.add(roleReference(call.get(
                            "/clients/" + Uris.segment(client) + "/roles/" + Uris.segment(role),
                            Map.of(),
                            "GET /clients/{client}/roles/{name}")
                    .object(id + ": the client role")));
        }
        return roles;
    }

    /**
     * The role names, each one taken whole and checked against the connection's {@code allowed-roles} before the
     * first request: a realm role ({@code client == null}) must be listed by its name, a client role as {@code
     * <clientId>/<roleName>}. An empty list refuses every role, the single entry {@code *} allows every role.
     *
     * @param client the {@code clientId} of the roles, {@code null} for realm roles
     */
    List<String> roleNames(KeycloakAdminClient.Call call, Params p, String client) {
        List<String> names = p.strings("roles");
        if (names.isEmpty()) {
            throw new KeycloakAdminException(id + ": parameter 'roles' is required");
        }
        for (String name : names) {
            checkedSegment("roles", name, 255);
        }
        List<String> allowed = call.allowedRoles();
        if (allowed.isEmpty()) {
            throw new KeycloakAdminException(id + ": the connection's allowed-roles is empty, which refuses every"
                    + " role change; list the roles processes may grant (realm roles by name, client roles as"
                    + " <clientId>/<roleName>), or set the single entry '*' to allow every role");
        }
        if (allowed.equals(List.of(KeycloakAdminConnectionConfig.ALLOW_ALL))) {
            return names;
        }
        for (String name : names) {
            if (name.contains("/")) {
                // "a/b" as a realm role, or role "b/c" of client "a", could not be told from another entry
                throw new KeycloakAdminException(id + ": a role in parameter 'roles' contains '/', which the"
                        + " connection's allowed-roles cannot name unambiguously; only '*' allows such a role");
            }
            String entry = client == null ? name : client + "/" + name;
            if (!allowed.contains(entry)) {
                throw new KeycloakAdminException(
                        id + ": a role in parameter 'roles' is not in the connection's" + " allowed-roles"
                                + (client == null ? "" : " (a client role is listed as <clientId>/<roleName>)"));
            }
        }
        return names;
    }

    /** The {@code id} and {@code name} of a role: what the role mapping endpoints read. */
    private Map<String, Object> roleReference(Map<String, Object> role) {
        Map<String, Object> reference = new LinkedHashMap<>();
        reference.put("id", required(role, "id", String.class));
        reference.put("name", required(role, "name", String.class));
        return reference;
    }

    /** The {@code client} parameter of the client role operations: required, checked before any request. */
    String clientParameter(Params p) {
        return checkedSegment("client", p.required("client"), 255);
    }

    /** The internal id of the client whose {@code clientId} is {@code clientId}. */
    String resolveClient(KeycloakAdminClient.Call call, String clientId) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("clientId", clientId);
        query.put("search", "false");
        List<Map<String, Object>> clients =
                objects(call.get("/clients", query, "GET /clients").array(id + ": the clients found"), "the clients");
        if (clients.isEmpty()) {
            throw new KeycloakAdminApiException(
                    id + ": no client with the given 'client' in realm '" + call.realm() + "'", 404, null);
        }
        if (clients.size() > 1) {
            throw new KeycloakAdminException(
                    id + ": more than one client matches 'client' in realm '" + call.realm() + "'");
        }
        return checkedId("id", required(clients.get(0), "id", String.class));
    }

    /** Required-action aliases ({@code VERIFY_EMAIL}, {@code UPDATE_PASSWORD}, {@code webauthn-register}, ...). */
    List<String> requiredActions(Params p, String name) {
        List<String> actions = p.keywords(name);
        for (String action : actions) {
            if (!ACTION.matcher(action).matches()) {
                throw new KeycloakAdminException(id + ": parameter '" + name + "' must hold required-action aliases"
                        + " (letters, digits, '_' and '-', for example VERIFY_EMAIL)");
            }
        }
        return actions;
    }

    /** An id that goes into a URL path: see {@link #checkedSegment}. */
    String checkedId(String name, String value) {
        return checkedSegment(name, value, LONGEST_USER_ID);
    }

    /**
     * A value that goes into a URL path or names a resource: non-blank, at most {@code max} characters, no
     * control characters and not {@code .} or {@code ..} (percent-encoding leaves those two unchanged, and
     * the server resolves them as dot segments: {@code /users/../groups/x} reaches another resource). The
     * message names the parameter, never the value.
     */
    String checkedSegment(String name, String value, int max) {
        if (value.isBlank()
                || value.length() > max
                || !value.chars().noneMatch(Character::isISOControl)
                || Uris.isDotSegment(value)) {
            throw new KeycloakAdminException(id + ": '" + name + "' must be 1 to " + max
                    + " characters without control characters, and not '.' or '..'");
        }
        return value;
    }

    /**
     * {@code emailVerified} as given; {@code true} needs the connection's {@code allow-email-verified}: a
     * verified email is what other systems trust, so process data must not set it by default.
     */
    Boolean verifiedEmail(KeycloakAdminClient.Call call, Params p) {
        Boolean verified = p.bool("emailVerified");
        if (Boolean.TRUE.equals(verified) && !call.allowEmailVerified()) {
            throw new KeycloakAdminException(id + ": 'emailVerified=true' is refused: set allow-email-verified=true"
                    + " on the connection to let processes mark an email as verified");
        }
        return verified;
    }

    /** The entries of a JSON array that must hold objects only. */
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> objects(List<?> array, String what) {
        List<Map<String, Object>> objects = new ArrayList<>();
        for (Object entry : array) {
            if (!(entry instanceof Map<?, ?> map)) {
                throw new KeycloakAdminException(id + ": " + what + " in Keycloak's answer are not JSON objects");
            }
            objects.add((Map<String, Object>) map);
        }
        return objects;
    }

    /** A field the answer must carry, with the expected type; fails loudly instead of returning a default. */
    <T> T required(Map<String, Object> json, String key, Class<T> type) {
        Object value = json.get(key);
        if (!type.isInstance(value)) {
            throw new KeycloakAdminException(id + ": Keycloak's answer has no '" + key + "' of the expected type");
        }
        return type.cast(value);
    }

    /** A field the answer may lack (a user without email); a present value of another type fails loudly. */
    <T> T optional(Map<String, Object> json, String key, Class<T> type) {
        Object value = json.get(key);
        if (value == null) {
            return null;
        }
        if (!type.isInstance(value)) {
            throw new KeycloakAdminException(id + ": Keycloak's answer has a '" + key + "' of an unexpected type");
        }
        return type.cast(value);
    }

    private static void putText(Map<String, Object> body, Params p, String name) {
        String value = p.string(name);
        if (value != null) {
            body.put(name, value);
        }
    }

    /** The segment after {@code marker} in a {@code Location} header, or {@code null} when there is none. */
    static String lastSegment(String location, String marker) {
        int at = location.lastIndexOf(marker);
        if (at < 0) {
            return null;
        }
        String segment = location.substring(at + marker.length());
        if (segment.isEmpty() || segment.contains("/") || segment.contains("?") || segment.length() > LONGEST_USER_ID) {
            return null;
        }
        return segment;
    }

    private static Map<String, Object> userResult(String userId) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("userId", userId);
        return result;
    }

    private static Map<String, Object> countResult(String userId, String countName, int count) {
        Map<String, Object> result = userResult(userId);
        result.put(countName, count);
        return result;
    }
}

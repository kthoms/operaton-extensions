/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import io.github.kthoms.operaton.connector.keycloakadmin.internal.Uris;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration of one named Keycloak connection: the server, the realm whose users the operations
 * manage, the confidential client whose service account calls the Admin REST API, and the transport
 * settings. A plain mutable bean so it binds from Spring Boot properties, XML or code; {@link
 * KeycloakAdminRegistry} validates a copy at startup and never reads the bean again.
 *
 * <p>Authentication is the OAuth 2.0 client credentials grant of the client {@code client-id} in the
 * realm {@code auth-realm} (the managed realm when not set). The client secret is only ever read from
 * configuration, never from a process variable, and it does not appear in {@link #toString()}, logs or
 * exception messages.
 */
public class KeycloakAdminConnectionConfig {

    private static final Logger LOG = LoggerFactory.getLogger(KeycloakAdminConnectionConfig.class);

    /** The longest accepted {@code connect-timeout} and {@code request-timeout}. */
    static final Duration MAX_TIMEOUT = Duration.ofMinutes(10);
    /** The longest accepted {@code retry-delay}, {@code max-retry-wait} and {@code max-call-duration}. */
    static final Duration MAX_WAIT = Duration.ofHours(1);
    /** The largest accepted {@code max-retries}. */
    static final int MAX_RETRIES = 10;
    /** The single entry of {@code allowed-roles} or {@code allowed-group-paths} that allows every role or group. */
    public static final String ALLOW_ALL = "*";

    private String serverUrl;
    private String realm;
    private String authRealm;
    private String clientId;
    private String clientSecret;
    private boolean allowInsecureHttp;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(20);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofMillis(500);
    private Duration maxRetryWait = Duration.ofSeconds(5);
    private Duration maxCallDuration = Duration.ofMinutes(2);
    private List<String> allowedRoles = List.of();
    private List<String> allowedGroupPaths = List.of();
    private boolean allowEmailVerified;

    /**
     * The Keycloak base URL, for example {@code https://sso.example.com} (with the context path, such as
     * {@code /auth}, if the server has one); required. {@code https}; {@code http} only for a loopback host
     * or with {@link #isAllowInsecureHttp()}.
     */
    public String getServerUrl() {
        return serverUrl;
    }

    public void setServerUrl(String serverUrl) {
        this.serverUrl = trimSlash(serverUrl);
    }

    /** The realm whose users, groups and roles the operations manage; required. */
    public String getRealm() {
        return realm;
    }

    public void setRealm(String realm) {
        this.realm = blankToNull(realm);
    }

    /** The realm of the client {@code client-id} (for example {@code master}); default: {@link #getRealm()}. */
    public String getAuthRealm() {
        return authRealm;
    }

    public void setAuthRealm(String authRealm) {
        this.authRealm = blankToNull(authRealm);
    }

    /** The confidential client with "Service accounts roles" enabled; required. */
    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = blankToNull(clientId);
    }

    /** The client's secret; required; a secret. */
    public String getClientSecret() {
        return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
        this.clientSecret = blankToNull(clientSecret);
    }

    /**
     * Whether {@code http} is accepted for a host other than localhost; default {@code false}. The client
     * secret and the access tokens then travel unencrypted: only for a private network you trust.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** Time allowed to connect; default 10 s, at most 10 min. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Time allowed per request attempt, the complete answer included; default 20 s, at most 10 min. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /** How often a retryable answer is retried; default 2, 0 to 10, 0 disables retries. */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** The first backoff; doubles with each retry up to {@link #getMaxRetryWait()}. Default 500 ms, at most 1 h. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /**
     * The longest single wait; a longer {@code Retry-After} fails the call at once (the job fails and the
     * engine's retry cycle takes over). Default 5 s, at most 1 h.
     */
    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /**
     * The longest one connector call may take: the token request, the lookups, the change, every retry and
     * every wait together. Default 2 min; at least {@code request-timeout}, at most 1 h. Keep it below the
     * job executor's lock time (Operaton's default {@code lockTimeInMillis} is 300000): the plugin warns at
     * startup when it is longer.
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /**
     * The roles that processes may add to or remove from users through this connection. A realm role entry is
     * the role name ({@code employee}); a client role entry is {@code <clientId>/<roleName>} ({@code
     * intranet/reader}) and matches only that client's role. The single entry {@link #ALLOW_ALL} allows every
     * role. Empty (the default) refuses every role change: the call fails before any request, naming this
     * property. Compared exactly; a composite role on the list also grants the roles it contains. An entry
     * cannot hold a comma when it is set from a property text; set the list in code then.
     */
    public List<String> getAllowedRoles() {
        return allowedRoles;
    }

    public void setAllowedRoles(List<String> allowedRoles) {
        this.allowedRoles =
                allowedRoles == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(allowedRoles));
    }

    /**
     * The group paths (for example {@code /departments/engineering}) that processes may add users to or remove
     * them from through this connection. The single entry {@link #ALLOW_ALL} allows every group, by path or by
     * id. Empty (the default) refuses every group membership change: the call fails before any request, naming
     * this property. Compared exactly. While the list names paths, groups given by id are refused, because an
     * id cannot be checked against a path without a request.
     */
    public List<String> getAllowedGroupPaths() {
        return allowedGroupPaths;
    }

    public void setAllowedGroupPaths(List<String> allowedGroupPaths) {
        this.allowedGroupPaths = allowedGroupPaths == null
                ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(allowedGroupPaths));
    }

    /**
     * Whether a process may set {@code emailVerified=true} on create and update; default {@code false}. A
     * verified email is what other systems trust to link or sign in an account, so a value from process data
     * must not set it unless the model's author is trusted with that.
     */
    public boolean isAllowEmailVerified() {
        return allowEmailVerified;
    }

    public void setAllowEmailVerified(boolean allowEmailVerified) {
        this.allowEmailVerified = allowEmailVerified;
    }

    /** The realm of the client: {@code auth-realm}, else {@code realm}. */
    String effectiveAuthRealm() {
        return authRealm != null ? authRealm : realm;
    }

    /**
     * A copy of every setting. {@link KeycloakAdminRegistry} validates and keeps a copy, so a later change
     * of the bound bean (a property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    KeycloakAdminConnectionConfig copy() {
        KeycloakAdminConnectionConfig copy = new KeycloakAdminConnectionConfig();
        copy.serverUrl = serverUrl;
        copy.realm = realm;
        copy.authRealm = authRealm;
        copy.clientId = clientId;
        copy.clientSecret = clientSecret;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxRetries = maxRetries;
        copy.retryDelay = retryDelay;
        copy.maxRetryWait = maxRetryWait;
        copy.maxCallDuration = maxCallDuration;
        copy.allowedRoles = allowedRoles;
        copy.allowedGroupPaths = allowedGroupPaths;
        copy.allowEmailVerified = allowEmailVerified;
        return copy;
    }

    /** Checks the configuration; throws {@link KeycloakAdminException} naming the connection and the problem. */
    void validate(String name) {
        String where = "Keycloak connection '" + name + "': ";
        checkUrl(name, where);
        if (realm == null) {
            throw new KeycloakAdminException(where + "realm (the realm whose users are managed) is required");
        }
        checkName(where, "realm", realm);
        if (authRealm != null) {
            checkName(where, "auth-realm", authRealm);
        }
        if (clientId == null) {
            throw new KeycloakAdminException(where + "client-id (the service-account client) is required");
        }
        checkName(where, "client-id", clientId);
        if (clientSecret == null) {
            throw new KeycloakAdminException(where + "client-secret is required");
        }
        if (!clientSecret.chars().allMatch(c -> c >= 0x21 && c <= 0x7E)) {
            // the value is a secret: the message names the property, never the value
            throw new KeycloakAdminException(where + "client-secret must consist of visible ASCII characters only"
                    + " (no spaces, control or non-ASCII characters)");
        }
        checkAllowedRoles(where);
        checkAllowedGroupPaths(where);
        checkDuration(where, "connect-timeout", connectTimeout, MAX_TIMEOUT);
        checkDuration(where, "request-timeout", requestTimeout, MAX_TIMEOUT);
        if (maxRetries < 0 || maxRetries > MAX_RETRIES) {
            throw new KeycloakAdminException(
                    where + "max-retries must be between 0 and " + MAX_RETRIES + ", was " + maxRetries);
        }
        checkDuration(where, "retry-delay", retryDelay, MAX_WAIT);
        checkDuration(where, "max-retry-wait", maxRetryWait, MAX_WAIT);
        checkDuration(where, "max-call-duration", maxCallDuration, MAX_WAIT);
        if (maxCallDuration.compareTo(requestTimeout) < 0) {
            throw new KeycloakAdminException(where + "max-call-duration " + maxCallDuration
                    + " is shorter than request-timeout " + requestTimeout
                    + ": not even one request could finish; raise max-call-duration or lower request-timeout");
        }
    }

    /**
     * The secret travels to this URL: an absolute {@code https} URL without query, fragment or user info;
     * {@code http} only for a loopback host or with {@code allow-insecure-http}.
     */
    private void checkUrl(String name, String where) {
        if (serverUrl == null) {
            throw new KeycloakAdminException(where + "server-url is required");
        }
        URI uri;
        try {
            uri = URI.create(serverUrl);
        } catch (IllegalArgumentException e) {
            throw new KeycloakAdminException(where + "server-url is not a valid URL", e);
        }
        String scheme = uri.getScheme();
        if (uri.getHost() == null
                || !("https".equals(scheme) || "http".equals(scheme))
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || uri.getRawUserInfo() != null) {
            throw new KeycloakAdminException(where + "server-url must be an absolute http or https URL without query,"
                    + " fragment or user info, for example https://sso.example.com");
        }
        if ("http".equals(scheme) && !loopback(uri.getHost())) {
            if (!allowInsecureHttp) {
                throw new KeycloakAdminException(where + "server-url uses http to a host other than localhost: the"
                        + " client secret and the access tokens would travel unencrypted; use https, or set"
                        + " allow-insecure-http=true for a private network you trust");
            }
            LOG.warn(
                    "Keycloak connection '{}': allow-insecure-http is set, the client secret and the access tokens"
                            + " travel unencrypted to {}",
                    name,
                    uri.getHost());
        }
    }

    private static boolean loopback(String host) {
        return host != null && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
    }

    private void checkAllowedRoles(String where) {
        if (checkAllowAll(where, "allowed-roles", allowedRoles)) {
            return;
        }
        for (String role : allowedRoles) {
            if (!validRoleEntry(role)) {
                throw new KeycloakAdminException(
                        where + "allowed-roles must hold role names (realm roles) or"
                                + " <clientId>/<roleName> (client roles), each part 1 to 255 characters without control"
                                + " characters or surrounding spaces and not '.' or '..', the role name without '/'; or the single entry '*'");
            }
        }
    }

    /** A realm role name, or {@code <clientId>/<roleName>} split at the last {@code /}; both parts non-blank. */
    private static boolean validRoleEntry(String entry) {
        if (entry == null || entry.isBlank() || !entry.equals(entry.strip()) || hasControl(entry)) {
            return false;
        }
        int slash = entry.lastIndexOf('/');
        String role = entry.substring(slash + 1);
        boolean valid =
                !role.isBlank() && role.equals(role.strip()) && role.length() <= 255 && !Uris.isDotSegment(role);
        if (slash >= 0) {
            String client = entry.substring(0, slash);
            valid &= !client.isBlank()
                    && client.equals(client.strip())
                    && client.length() <= 255
                    && !Uris.isDotSegment(client);
        }
        return valid;
    }

    /**
     * Whether {@code entries} is the single entry {@link #ALLOW_ALL}; fails when {@code *} is one of several
     * entries, which would read as a list but allow everything.
     */
    private static boolean checkAllowAll(String where, String property, List<String> entries) {
        if (!entries.contains(ALLOW_ALL)) {
            return false;
        }
        if (entries.size() > 1) {
            throw new KeycloakAdminException(where + property + ": '*' allows everything and must be the only"
                    + " entry; remove the other entries, or remove '*' to allow only the listed ones");
        }
        return true;
    }

    private void checkAllowedGroupPaths(String where) {
        if (checkAllowAll(where, "allowed-group-paths", allowedGroupPaths)) {
            return;
        }
        for (String path : allowedGroupPaths) {
            boolean valid = path != null
                    && path.startsWith("/")
                    && path.equals(path.stripTrailing())
                    && path.length() <= 1000
                    && !hasControl(path);
            if (valid) {
                for (String segment : path.substring(1).split("/", -1)) {
                    valid &= !segment.isEmpty() && !Uris.isDotSegment(segment);
                }
            }
            if (!valid) {
                throw new KeycloakAdminException(where + "allowed-group-paths must hold group paths such as"
                        + " /departments/engineering: a leading '/', no empty segment, no '.' or '..' segment,"
                        + " no control characters, no trailing space");
            }
        }
    }

    private static boolean hasControl(String value) {
        return value.chars().anyMatch(Character::isISOControl);
    }

    /**
     * Realm and client names travel in URL paths and query strings: no control characters, at most 255
     * characters, and not a dot segment.
     */
    private static void checkName(String where, String property, String value) {
        if (value.length() > 255 || hasControl(value) || Uris.isDotSegment(value)) {
            throw new KeycloakAdminException(where + property
                    + " must be a name of at most 255 characters without control characters, and not '.' or '..'");
        }
    }

    private static void checkDuration(String where, String property, Duration value, Duration max) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new KeycloakAdminException(where + property + " must be a positive duration, was " + value);
        }
        if (value.compareTo(max) > 0) {
            throw new KeycloakAdminException(where + property + " must be at most " + max + ", was " + value);
        }
    }

    private static String trimSlash(String value) {
        String text = blankToNull(value);
        while (text != null && text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        return text;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "KeycloakAdminConnectionConfig[serverUrl=" + serverUrl + ", realm=" + realm + ", clientId=" + clientId
                + ", client secret hidden]";
    }
}

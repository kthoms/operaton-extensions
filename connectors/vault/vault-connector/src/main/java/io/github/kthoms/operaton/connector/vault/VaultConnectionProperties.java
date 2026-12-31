/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Configuration of one named Vault connection: the address, the namespace, the authentication (a
 * token or AppRole), the mount paths of the Transit and KV version 2 secrets engines, TLS and the
 * deadlines. A plain mutable bean so it binds from Spring Boot properties, XML or code; {@link
 * VaultRegistry} validates a copy at startup and never reads the bean again.
 *
 * <p>The token and the AppRole secret id are only ever read from configuration, never from a
 * process variable, and they do not appear in {@link #toString()}, logs or exception messages.
 */
public class VaultConnectionProperties {

    /** {@link #getAuthMethod()} for a fixed Vault token. */
    public static final String AUTH_TOKEN = "token";
    /** {@link #getAuthMethod()} for a login with an AppRole role id and secret id. */
    public static final String AUTH_APPROLE = "approle";

    /** The largest accepted {@link #getRequestTimeout()}. */
    static final Duration MAX_REQUEST_TIMEOUT = Duration.ofMinutes(2);
    /** The largest accepted {@link #getMaxCallDuration()}: below Operaton's default job lock time (5 minutes). */
    static final Duration MAX_CALL_DURATION = Duration.ofMinutes(4);

    private static final Duration MIN_TIMEOUT = Duration.ofMillis(100);
    private static final Pattern PATH = Pattern.compile("[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)*");

    private String address;
    private String namespace;
    private String authMethod = AUTH_TOKEN;
    private String token;
    private AppRole approle = new AppRole();
    private String transitMount = "transit";
    private String kvMount = "secret";
    private String tlsCaFile;
    private boolean allowInsecureHttp;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration requestTimeout = Duration.ofSeconds(10);
    private Duration maxCallDuration = Duration.ofSeconds(30);
    private int stringVariableLimit = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The AppRole settings ({@code approle.*}), used with {@code auth-method: approle}. */
    public static class AppRole {

        private String authMount = "approle";
        private String roleId;
        private String secretId;

        /** Mount path of the AppRole auth method; default {@code approle}. */
        public String getAuthMount() {
            return authMount;
        }

        public void setAuthMount(String authMount) {
            this.authMount = trimSlashes(authMount);
        }

        /** The role id; required with {@code approle}. */
        public String getRoleId() {
            return roleId;
        }

        public void setRoleId(String roleId) {
            this.roleId = blankToNull(roleId);
        }

        /** The secret id; required with {@code approle}; a secret. */
        public String getSecretId() {
            return secretId;
        }

        public void setSecretId(String secretId) {
            this.secretId = blankToNull(secretId);
        }

        AppRole copy() {
            AppRole copy = new AppRole();
            copy.authMount = authMount;
            copy.roleId = roleId;
            copy.secretId = secretId;
            return copy;
        }

        @Override
        public String toString() {
            return "AppRole[authMount=" + authMount + ", roleId=" + (roleId == null ? "none" : "set") + ", secretId="
                    + (secretId == null ? "none" : "***") + "]";
        }
    }

    /**
     * The Vault address, for example {@code https://vault.example.org:8200}; required. A path is kept
     * ({@code https://gateway.example.org/vault} sends requests to {@code .../vault/v1/...}).
     */
    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        String text = blankToNull(address);
        while (text != null && text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        this.address = text;
    }

    /** The Vault Enterprise or OpenBao namespace sent as {@code X-Vault-Namespace}; none by default. */
    public String getNamespace() {
        return namespace;
    }

    public void setNamespace(String namespace) {
        this.namespace = trimSlashes(namespace);
    }

    /** {@value #AUTH_TOKEN} (default) or {@value #AUTH_APPROLE}. */
    public String getAuthMethod() {
        return authMethod;
    }

    public void setAuthMethod(String authMethod) {
        String text = blankToNull(authMethod);
        this.authMethod = text == null ? null : text.toLowerCase(Locale.ROOT);
    }

    /** The Vault token; required with {@code token}, refused with {@code approle}; a secret. */
    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = blankToNull(token);
    }

    /** The AppRole settings. */
    public AppRole getApprole() {
        return approle;
    }

    public void setApprole(AppRole approle) {
        this.approle = approle;
    }

    /** Mount path of the Transit secrets engine; default {@code transit}. */
    public String getTransitMount() {
        return transitMount;
    }

    public void setTransitMount(String transitMount) {
        this.transitMount = trimSlashes(transitMount);
    }

    /** Mount path of the KV version 2 secrets engine; default {@code secret}. */
    public String getKvMount() {
        return kvMount;
    }

    public void setKvMount(String kvMount) {
        this.kvMount = trimSlashes(kvMount);
    }

    /** A PEM file with the CA certificate(s) to trust for {@code https}; the JVM's trust store when unset. */
    public String getTlsCaFile() {
        return tlsCaFile;
    }

    public void setTlsCaFile(String tlsCaFile) {
        this.tlsCaFile = blankToNull(tlsCaFile);
    }

    /** Allow {@code http} to a host that is not loopback; default {@code false}. Tokens then travel unencrypted. */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** Time allowed to open a connection; default 5 s, from 100 ms to {@code request-timeout}. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Deadline of one HTTP request, the complete answer included; default 10 s, from 100 ms to 2 minutes. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /**
     * Deadline of one connector call, every request of it included (an AppRole login, the metadata
     * read of a {@code cas} delete, the repeat after a refused AppRole token); default 30 s, from
     * {@code request-timeout} to 4 minutes, below Operaton's default job lock time of 5 minutes.
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /**
     * The longest text a result ({@code ciphertext}, {@code signature}, {@code hmac}) may have; default 2000
     * (the string variable width on Oracle), at most 4000. A longer one fails the call, because the output mapping
     * stores a string variable.
     */
    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    boolean isAppRole() {
        return AUTH_APPROLE.equals(authMethod);
    }

    boolean isLoopbackHttp() {
        URI uri = URI.create(address);
        return "http".equals(uri.getScheme()) && isLoopback(uri.getHost());
    }

    boolean isHttp() {
        return "http".equals(URI.create(address).getScheme());
    }

    /**
     * A copy of every setting. {@link VaultRegistry} validates and keeps a copy, so a later change of
     * the bound bean can never bypass {@link #validate(String)}.
     */
    VaultConnectionProperties copy() {
        VaultConnectionProperties copy = new VaultConnectionProperties();
        copy.address = address;
        copy.namespace = namespace;
        copy.authMethod = authMethod;
        copy.token = token;
        copy.approle = approle == null ? null : approle.copy();
        copy.transitMount = transitMount;
        copy.kvMount = kvMount;
        copy.tlsCaFile = tlsCaFile;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxCallDuration = maxCallDuration;
        copy.stringVariableLimit = stringVariableLimit;
        return copy;
    }

    /** Checks the configuration; throws {@link VaultConnectorException} naming the connection and the property. */
    void validate(String name) {
        String where = "Vault connection '" + name + "': ";
        checkAddress(where);
        if (namespace != null) {
            checkPath(where, "namespace", namespace);
        }
        checkPath(where, "transit-mount", transitMount);
        checkPath(where, "kv-mount", kvMount);
        if (approle == null) {
            throw new VaultConnectorException(where + "approle must not be null");
        }
        if (AUTH_TOKEN.equals(authMethod)) {
            if (token == null) {
                throw new VaultConnectorException(where + "token is required with auth-method token");
            }
            checkVisibleAscii(where, "token", token);
            if (approle.roleId != null || approle.secretId != null) {
                throw new VaultConnectorException(
                        where + "approle.role-id and approle.secret-id must be unset with auth-method token");
            }
        } else if (AUTH_APPROLE.equals(authMethod)) {
            if (token != null) {
                throw new VaultConnectorException(where + "token must be unset with auth-method approle");
            }
            if (approle.roleId == null) {
                throw new VaultConnectorException(where + "approle.role-id is required with auth-method approle");
            }
            if (approle.secretId == null) {
                throw new VaultConnectorException(where + "approle.secret-id is required with auth-method approle");
            }
            checkVisibleAscii(where, "approle.role-id", approle.roleId);
            checkVisibleAscii(where, "approle.secret-id", approle.secretId);
            checkPath(where, "approle.auth-mount", approle.authMount);
        } else {
            throw new VaultConnectorException(where + "auth-method must be 'token' or 'approle', was "
                    + (authMethod == null ? "empty" : "'" + authMethod + "'"));
        }
        if (tlsCaFile != null) {
            if (isHttp()) {
                throw new VaultConnectorException(where + "tls-ca-file is set, but the address uses http");
            }
            if (!Files.isRegularFile(Path.of(tlsCaFile)) || !Files.isReadable(Path.of(tlsCaFile))) {
                throw new VaultConnectorException(where + "tls-ca-file " + tlsCaFile + " is not a readable file");
            }
        }
        checkDuration(where, "request-timeout", requestTimeout, MIN_TIMEOUT, MAX_REQUEST_TIMEOUT);
        checkDuration(where, "connect-timeout", connectTimeout, MIN_TIMEOUT, requestTimeout);
        checkDuration(where, "max-call-duration", maxCallDuration, requestTimeout, MAX_CALL_DURATION);
        LongText.checkLimit(stringVariableLimit, where);
    }

    private void checkAddress(String where) {
        if (address == null) {
            throw new VaultConnectorException(where + "address is required");
        }
        URI uri;
        try {
            uri = URI.create(address);
        } catch (IllegalArgumentException e) {
            throw new VaultConnectorException(where + "address is not a valid URL", e);
        }
        String scheme = uri.getScheme();
        if (!("https".equals(scheme) || "http".equals(scheme))
                || uri.getHost() == null
                || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            throw new VaultConnectorException(where
                    + "address must be an absolute http or https URL with a host and without user info, query or"
                    + " fragment");
        }
        if ("http".equals(scheme) && !isLoopback(uri.getHost()) && !allowInsecureHttp) {
            throw new VaultConnectorException(
                    where + "address uses http to a host that is not loopback; use https, or set"
                            + " allow-insecure-http (tokens and values then travel unencrypted)");
        }
    }

    private static boolean isLoopback(String host) {
        return host != null
                && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]") || host.equals("::1"));
    }

    private static void checkPath(String where, String property, String value) {
        if (value == null
                || !PATH.matcher(value).matches()
                || Arrays.stream(value.split("/", -1))
                        .anyMatch(segment -> segment.equals(".") || segment.equals(".."))) {
            throw new VaultConnectorException(where + property
                    + " must be a path of letters, digits, '_', '.' and '-' segments separated by '/', without a"
                    + " '.' or '..' segment");
        }
    }

    private static void checkVisibleAscii(String where, String property, String value) {
        if (!value.chars().allMatch(c -> c >= 0x21 && c <= 0x7E)) {
            // a secret: the message names the property, never the value
            throw new VaultConnectorException(where + property + " must consist of visible ASCII characters only");
        }
    }

    private static void checkDuration(String where, String property, Duration value, Duration min, Duration max) {
        if (value == null || value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            throw new VaultConnectorException(
                    where + property + " must be between " + min + " and " + max + ", was " + value);
        }
    }

    private static String trimSlashes(String value) {
        String text = blankToNull(value);
        while (text != null && text.startsWith("/")) {
            text = text.substring(1);
        }
        while (text != null && text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        return text == null || text.isEmpty() ? null : text;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "VaultConnectionProperties[address=" + address + ", namespace=" + namespace + ", authMethod="
                + authMethod
                + ", token=" + (token == null ? "none" : "***") + ", approle=" + approle + ", transitMount="
                + transitMount + ", kvMount=" + kvMount + ", tlsCaFile=" + tlsCaFile + ", allowInsecureHttp="
                + allowInsecureHttp + ", connectTimeout=" + connectTimeout + ", requestTimeout=" + requestTimeout
                + ", maxCallDuration=" + maxCallDuration + ", stringVariableLimit=" + stringVariableLimit + "]";
    }
}

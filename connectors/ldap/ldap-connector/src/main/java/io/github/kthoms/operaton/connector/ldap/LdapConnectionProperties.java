/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;

/**
 * Settings of one named directory connection. A call selects a connection with its {@code connection} input (default
 * {@code default}). Plain bean (also bound by the Spring Boot starter); {@link #validate(String)} runs when the
 * registry is built.
 */
public class LdapConnectionProperties {

    private String url;
    private String bindDn;
    private String bindPassword;
    private String baseDn;
    private boolean startTls;
    private String trustStore;
    private String trustStorePassword;
    private String trustStoreType = "PKCS12";
    private boolean verifyHostname = true;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration responseTimeout = Duration.ofSeconds(30);
    private int maxConnections = 4;
    private boolean verifyOnStartup = true;
    private int defaultSizeLimit = 1000;
    private Duration defaultTimeLimit = Duration.ZERO;

    /** {@code ldap://host[:389]} or {@code ldaps://host[:636]}. */
    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    /** DN of the service account the pool binds as; empty for an anonymous connection. */
    public String getBindDn() {
        return bindDn;
    }

    public void setBindDn(String bindDn) {
        this.bindDn = bindDn;
    }

    /** Password of the service account. Never defaulted and never logged. */
    public String getBindPassword() {
        return bindPassword;
    }

    public void setBindPassword(String bindPassword) {
        this.bindPassword = bindPassword;
    }

    /** Base DN used when a search call has no {@code base}. */
    public String getBaseDn() {
        return baseDn;
    }

    public void setBaseDn(String baseDn) {
        this.baseDn = baseDn;
    }

    /** Upgrade a plain {@code ldap://} connection with StartTLS. Not allowed with {@code ldaps://}. */
    public boolean isStartTls() {
        return startTls;
    }

    public void setStartTls(boolean startTls) {
        this.startTls = startTls;
    }

    /** Trust store file with the directory's CA certificate; empty uses the JVM's default trust. */
    public String getTrustStore() {
        return trustStore;
    }

    public void setTrustStore(String trustStore) {
        this.trustStore = trustStore;
    }

    public String getTrustStorePassword() {
        return trustStorePassword;
    }

    public void setTrustStorePassword(String trustStorePassword) {
        this.trustStorePassword = trustStorePassword;
    }

    public String getTrustStoreType() {
        return trustStoreType;
    }

    public void setTrustStoreType(String trustStoreType) {
        this.trustStoreType = trustStoreType;
    }

    /** Check that the server certificate matches the host name of the URL (TLS only). */
    public boolean isVerifyHostname() {
        return verifyHostname;
    }

    public void setVerifyHostname(boolean verifyHostname) {
        this.verifyHostname = verifyHostname;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** How long a request waits for the directory's reply; zero waits forever. */
    public Duration getResponseTimeout() {
        return responseTimeout;
    }

    public void setResponseTimeout(Duration responseTimeout) {
        this.responseTimeout = responseTimeout;
    }

    public int getMaxConnections() {
        return maxConnections;
    }

    public void setMaxConnections(int maxConnections) {
        this.maxConnections = maxConnections;
    }

    /**
     * Connect and bind when the engine starts, so a wrong URL or password stops the start. With {@code false} the pool
     * connects on first use.
     */
    public boolean isVerifyOnStartup() {
        return verifyOnStartup;
    }

    public void setVerifyOnStartup(boolean verifyOnStartup) {
        this.verifyOnStartup = verifyOnStartup;
    }

    /** Entries a search may return unless it sets {@code sizeLimit}; 0 is unlimited. */
    public int getDefaultSizeLimit() {
        return defaultSizeLimit;
    }

    public void setDefaultSizeLimit(int defaultSizeLimit) {
        this.defaultSizeLimit = defaultSizeLimit;
    }

    /** Server-side time limit of a search unless it sets {@code timeLimit}; zero is the server's default. */
    public Duration getDefaultTimeLimit() {
        return defaultTimeLimit;
    }

    public void setDefaultTimeLimit(Duration defaultTimeLimit) {
        this.defaultTimeLimit = defaultTimeLimit;
    }

    static boolean isSet(String value) {
        return value != null && !value.isBlank();
    }

    /** Parsed {@link #getUrl()}. */
    URI uri(String name) {
        if (!isSet(url)) {
            throw new LdapConnectorException(
                    "Connection '" + name + "' needs a url (ldap://host:port or ldaps://host:port)");
        }
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (URISyntaxException e) {
            // the URL may carry a password: report the reason only, never the text
            throw new LdapConnectorException("Connection '" + name + "': invalid url: " + e.getReason(), e);
        }
        if (uri.getUserInfo() != null) {
            throw new LdapConnectorException("Connection '" + name + "': the url must not contain credentials;"
                    + " set bind-dn and bind-password");
        }
        String scheme = uri.getScheme();
        if (!"ldap".equalsIgnoreCase(scheme) && !"ldaps".equalsIgnoreCase(scheme)) {
            throw new LdapConnectorException("Connection '" + name + "': the url must start with ldap:// or ldaps://");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new LdapConnectorException("Connection '" + name
                    + "': the url has no host (expected ldap://host[:port] or ldaps://host[:port])");
        }
        if ((uri.getPath() != null && !uri.getPath().isEmpty() && !uri.getPath().equals("/"))
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            throw new LdapConnectorException("Connection '" + name
                    + "': the url must only contain scheme, host and port; put the base DN in base-dn");
        }
        return uri;
    }

    boolean isLdaps(URI uri) {
        return "ldaps".equalsIgnoreCase(uri.getScheme());
    }

    int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : isLdaps(uri) ? 636 : 389;
    }

    /** @throws LdapConnectorException if the settings are inconsistent */
    void validate(String name) {
        URI uri = uri(name);
        if (startTls && isLdaps(uri)) {
            throw new LdapConnectorException(
                    "Connection '" + name + "': start-tls cannot be combined with an ldaps:// url");
        }
        if (isSet(bindPassword) && !isSet(bindDn)) {
            throw new LdapConnectorException("Connection '" + name + "' has a bind-password but no bind-dn");
        }
        if (isSet(bindDn) && !isSet(bindPassword)) {
            throw new LdapConnectorException("Connection '" + name
                    + "' has a bind-dn but no bind-password (an empty password would bind anonymously)");
        }
        if (maxConnections < 1) {
            throw new LdapConnectorException("Connection '" + name + "': max-connections must be at least 1");
        }
        if (connectTimeout == null
                || connectTimeout.isNegative()
                || connectTimeout.compareTo(Duration.ofMillis(Integer.MAX_VALUE)) > 0) {
            throw new LdapConnectorException(
                    "Connection '" + name + "': connect-timeout must be between 0 and 2147483647 ms (about 24 days)");
        }
        if (responseTimeout == null || responseTimeout.isNegative()) {
            throw new LdapConnectorException("Connection '" + name + "': response-timeout must not be negative");
        }
        if (defaultSizeLimit < 0) {
            throw new LdapConnectorException("Connection '" + name + "': default-size-limit must not be negative");
        }
        if (defaultTimeLimit == null
                || defaultTimeLimit.isNegative()
                || defaultTimeLimit.compareTo(Duration.ofSeconds(Integer.MAX_VALUE)) > 0) {
            throw new LdapConnectorException(
                    "Connection '" + name + "': default-time-limit must be between 0 and 2147483647 seconds");
        }
        if (isSet(trustStore) && trustStorePassword == null) {
            throw new LdapConnectorException("Connection '" + name + "' has a trust-store but no trust-store-password");
        }
    }

    /**
     * A copy of every setting. The registry validates and keeps a copy, so a later change of the bound
     * bean (a property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    LdapConnectionProperties copy() {
        LdapConnectionProperties copy = new LdapConnectionProperties();
        copy.url = url;
        copy.bindDn = bindDn;
        copy.bindPassword = bindPassword;
        copy.baseDn = baseDn;
        copy.startTls = startTls;
        copy.trustStore = trustStore;
        copy.trustStorePassword = trustStorePassword;
        copy.trustStoreType = trustStoreType;
        copy.verifyHostname = verifyHostname;
        copy.connectTimeout = connectTimeout;
        copy.responseTimeout = responseTimeout;
        copy.maxConnections = maxConnections;
        copy.verifyOnStartup = verifyOnStartup;
        copy.defaultSizeLimit = defaultSizeLimit;
        copy.defaultTimeLimit = defaultTimeLimit;
        return copy;
    }
}

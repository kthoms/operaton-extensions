/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import java.time.Duration;

/**
 * Configuration of one named SMB server and share. A plain mutable bean so it binds from Spring Boot
 * properties, XML or code; {@link SmbServer} copies it when the server is registered and validates
 * the copy, so a later change to this object has no effect. The copy reads every setting, secrets
 * included, through the getters exactly once, at that moment: a subclass may override a getter (a
 * vault lookup, say), but the value is not looked up again, so to rotate a secret restart the
 * engine or application, or register the server again. The {@code password} is never part of {@link
 * #toString()}, of an exception message or of a log line, and a call cannot supply or override any
 * connection setting.
 *
 * <p>Secure by default: the connection uses SMB 3.0 or newer ({@code minDialect}), message signing is
 * required ({@code signingRequired}) and Kerberos, a guest session and an anonymous session are not
 * used: the connector authenticates with NTLM and the configured user and password only. Weaker settings
 * are explicit opt-ins whose names say so ({@code allowSmb2}, {@code signingRequired=false}).
 */
public class SmbServerConfig {

    /** Default limit for {@code smb-get} and for inbound file variables: 10 MiB. */
    public static final long DEFAULT_MAX_DOWNLOAD_BYTES = 10L * 1024 * 1024;

    /** The largest limit that can be configured; downloads are held in a byte array. */
    public static final long MAX_DOWNLOAD_BYTES_CEILING = Integer.MAX_VALUE - 16L;

    /** Default cap of the entries one listing returns. */
    public static final int DEFAULT_MAX_LIST_ENTRIES = 10_000;

    /** The SMB dialects {@code minDialect} accepts: {@code 3.0}, {@code 3.0.2}, {@code 3.1.1} and, with {@code allowSmb2}, {@code 2.0.2}, {@code 2.1}. */
    public static final String DEFAULT_MIN_DIALECT = "3.0";

    private String host;
    private int port = 445;
    private String share;
    private String domain;
    private String username;
    private String password;
    private String minDialect = DEFAULT_MIN_DIALECT;
    private boolean allowSmb2;
    private boolean signingRequired = true;
    private boolean encryptData;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration operationTimeout = Duration.ofSeconds(60);
    private long maxDownloadBytes = DEFAULT_MAX_DOWNLOAD_BYTES;
    private int maxListEntries = DEFAULT_MAX_LIST_ENTRIES;

    /** Host name or address of the file server. */
    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = blankToNull(host);
    }

    /** TCP port; 445 by default. */
    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    /** The share on the server (the first part of {@code \\host\share}); every path of a call is relative to its root. */
    public String getShare() {
        return share;
    }

    public void setShare(String share) {
        this.share = blankToNull(share);
    }

    /** The authentication domain or workgroup of the user; empty for a local account of the server. */
    public String getDomain() {
        return domain;
    }

    public void setDomain(String domain) {
        this.domain = blankToNull(domain);
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = blankToNull(username);
    }

    /** The user's password (NTLM authentication). Required; never defaulted, logged or echoed. */
    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password == null || password.isEmpty() ? null : password;
    }

    /**
     * The oldest SMB dialect the connection may negotiate: {@code 3.0} (default), {@code 3.0.2} or
     * {@code 3.1.1}. {@code 2.0.2} and {@code 2.1} are accepted only together with {@code allowSmb2}.
     */
    public String getMinDialect() {
        return minDialect;
    }

    public void setMinDialect(String minDialect) {
        this.minDialect = minDialect == null || minDialect.isBlank() ? null : minDialect.trim();
    }

    /** Opt-in: allow {@code minDialect} 2.0.2 or 2.1, which have no encryption and weaker signing. Default {@code false}. */
    public boolean isAllowSmb2() {
        return allowSmb2;
    }

    public void setAllowSmb2(boolean allowSmb2) {
        this.allowSmb2 = allowSmb2;
    }

    /**
     * {@code true} (default): the connection must be signed, so a man in the middle cannot alter it. {@code
     * false} only signs when the server asks for it.
     */
    public boolean isSigningRequired() {
        return signingRequired;
    }

    public void setSigningRequired(boolean signingRequired) {
        this.signingRequired = signingRequired;
    }

    /** {@code true}: encrypt all traffic (SMB 3 AES; the server must support it). Default {@code false}. */
    public boolean isEncryptData() {
        return encryptData;
    }

    public void setEncryptData(boolean encryptData) {
        this.encryptData = encryptData;
    }

    /** Time to establish the TCP connection. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /**
     * Deadline of one operation of a call (a request's response, and the whole of a download, an upload or a
     * listing); a stalled transfer fails the call.
     */
    public Duration getOperationTimeout() {
        return operationTimeout;
    }

    public void setOperationTimeout(Duration operationTimeout) {
        this.operationTimeout = operationTimeout;
    }

    /** Largest file {@code smb-get} loads, in bytes; larger files fail the call. */
    public long getMaxDownloadBytes() {
        return maxDownloadBytes;
    }

    public void setMaxDownloadBytes(long maxDownloadBytes) {
        this.maxDownloadBytes = maxDownloadBytes;
    }

    /** Largest number of entries one {@code smb-list} returns. */
    public int getMaxListEntries() {
        return maxListEntries;
    }

    public void setMaxListEntries(int maxListEntries) {
        this.maxListEntries = maxListEntries;
    }

    /**
     * An independent copy of all settings, secrets included; for the server's own use only. Every value
     * is read through its getter, so a subclass that overrides a getter (a vault lookup, say) is honoured.
     */
    SmbServerConfig copy() {
        SmbServerConfig copy = copyWithoutSecrets();
        copy.setPassword(getPassword());
        return copy;
    }

    /** An independent copy without the {@code password}; its getter is not called. */
    SmbServerConfig copyWithoutSecrets() {
        SmbServerConfig copy = new SmbServerConfig();
        copy.setHost(getHost());
        copy.setPort(getPort());
        copy.setShare(getShare());
        copy.setDomain(getDomain());
        copy.setUsername(getUsername());
        copy.setMinDialect(getMinDialect());
        copy.setAllowSmb2(isAllowSmb2());
        copy.setSigningRequired(isSigningRequired());
        copy.setEncryptData(isEncryptData());
        copy.setConnectTimeout(getConnectTimeout());
        copy.setOperationTimeout(getOperationTimeout());
        copy.setMaxDownloadBytes(getMaxDownloadBytes());
        copy.setMaxListEntries(getMaxListEntries());
        return copy;
    }

    /** Checks the configuration; throws {@link SmbConnectorException} naming the server and the problem. */
    void validate(String serverName) {
        String where = "SMB server '" + serverName + "': ";
        if (getHost() == null) {
            throw new SmbConnectorException(where + "host is required");
        }
        if (port < 1 || port > 65535) {
            throw new SmbConnectorException(where + "port must be between 1 and 65535, was " + port);
        }
        if (share == null) {
            throw new SmbConnectorException(where + "share is required");
        }
        if (share.contains("/") || share.contains("\\") || share.indexOf('\0') >= 0) {
            throw new SmbConnectorException(
                    where + "share must be the plain share name without '/' or '\\', was '" + share + "'");
        }
        if (username == null) {
            throw new SmbConnectorException(where + "username is required");
        }
        if (password == null) {
            throw new SmbConnectorException(where + "password is required");
        }
        SmbDialects.parse(where, minDialect, allowSmb2);
        if (maxDownloadBytes <= 0 || maxDownloadBytes > MAX_DOWNLOAD_BYTES_CEILING) {
            throw new SmbConnectorException(where + "max-download-bytes must be between 1 and "
                    + MAX_DOWNLOAD_BYTES_CEILING + ", was " + maxDownloadBytes);
        }
        if (maxListEntries < 1) {
            throw new SmbConnectorException(where + "max-list-entries must be positive, was " + maxListEntries);
        }
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "operation-timeout", operationTimeout);
        if (encryptData && !SmbDialects.parse(where, minDialect, allowSmb2).supportsEncryption()) {
            throw new SmbConnectorException(
                    where + "encrypt-data needs SMB 3 (min-dialect 3.0 or newer), SMB 2 cannot encrypt");
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new SmbConnectorException(where + property + " must be a positive duration, was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "SmbServerConfig[host=" + host + ", port=" + port + ", share=" + share + ", domain=" + domain
                + ", username=" + username + ", minDialect=" + minDialect + ", signingRequired=" + signingRequired
                + ", encryptData=" + encryptData + "]";
    }
}

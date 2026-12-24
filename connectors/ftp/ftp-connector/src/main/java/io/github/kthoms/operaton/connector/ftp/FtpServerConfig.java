/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.ZoneId;

/**
 * Configuration of one named FTP or FTPS server. A plain mutable bean so it binds from Spring Boot
 * properties, XML or code; {@link FtpServer} copies it when the server is registered and validates
 * the copy, so a later change to this object has no effect. The copy reads every setting, secrets
 * included, through the getters exactly once, at that moment: a subclass may override a getter (a
 * vault lookup, say), but the value is not looked up again, so to rotate a secret restart the
 * engine or application, or register the server again. The secrets ({@code password}, {@code
 * trustStorePassword}) are never part of {@link #toString()}, of an exception message or of a log
 * line, and a call cannot supply or override any connection setting.
 *
 * <p>TLS is on by default: {@link Security#EXPLICIT_TLS} (the control connection starts in clear
 * text and is upgraded with {@code AUTH TLS} before the user name is sent) with certificate and host
 * name verification. The data connections are encrypted as well ({@code PROT P}). Plain FTP sends the
 * password and every file unencrypted and is only possible with {@link Security#NONE} <em>and</em>
 * {@code allowPlainFtp=true}.
 */
public class FtpServerConfig {

    /** How the connection to the server is secured. */
    public enum Security {
        /** FTPS as in RFC 4217: connect in clear text, upgrade with {@code AUTH TLS}; the upgrade is mandatory. Port 21. */
        EXPLICIT_TLS,
        /** FTPS where TLS starts with the connection ("FTPS implicit"). Port 990. */
        IMPLICIT_TLS,
        /** No encryption. Refused unless {@code allowPlainFtp} is set. */
        NONE
    }

    /** Default limit for {@code ftp-get} and for inbound file variables: 10 MiB. */
    public static final long DEFAULT_MAX_DOWNLOAD_BYTES = 10L * 1024 * 1024;

    /** The largest limit that can be configured; downloads are held in a byte array. */
    public static final long MAX_DOWNLOAD_BYTES_CEILING = Integer.MAX_VALUE - 16L;

    /** Default cap of the entries one listing returns. */
    public static final int DEFAULT_MAX_LIST_ENTRIES = 10_000;

    /** Default cap of the lines read from the server for one directory listing, whatever the filter keeps. */
    public static final int DEFAULT_MAX_DIRECTORY_ENTRIES = 100_000;

    private String host;
    private int port;
    private String username;
    private String password;
    private Security security = Security.EXPLICIT_TLS;
    private boolean allowPlainFtp;
    private String trustStore;
    private String trustStorePassword;
    private String trustStoreType = "PKCS12";
    private boolean verifyHostname = true;
    private String tlsProtocols = "TLSv1.3,TLSv1.2";
    private boolean passiveMode = true;
    private boolean mlsd = true;
    private String systemKey;
    private String serverTimeZone = "UTC";
    private String controlEncoding = "UTF-8";
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration operationTimeout = Duration.ofSeconds(60);
    private static final Duration MAX_CALL_TIMEOUT = Duration.ofHours(24);
    private Duration callTimeout = Duration.ofMinutes(10);
    private long maxDownloadBytes = DEFAULT_MAX_DOWNLOAD_BYTES;
    private int maxListEntries = DEFAULT_MAX_LIST_ENTRIES;
    private int maxDirectoryEntries = DEFAULT_MAX_DIRECTORY_ENTRIES;

    /** Host name or address of the server. With TLS the certificate must match it. */
    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = blankToNull(host);
    }

    /** TCP port; 0 (default) means 21, or 990 for {@link Security#IMPLICIT_TLS}. */
    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    /** The port a connection uses: {@link #getPort()}, or the protocol's default when that is 0. */
    public int effectivePort() {
        return port != 0 ? port : security == Security.IMPLICIT_TLS ? 990 : 21;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = blankToNull(username);
    }

    /** The password. For an anonymous login give an e-mail address. */
    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password == null || password.isEmpty() ? null : password;
    }

    /** The security of the connection; {@link Security#EXPLICIT_TLS} by default. */
    public Security getSecurity() {
        return security;
    }

    public void setSecurity(Security security) {
        this.security = security;
    }

    /**
     * Allows {@link Security#NONE}: the user name, the password and every file travel unencrypted. {@code
     * false} by default; has no effect with TLS and is refused there, so a leftover switch is noticed.
     */
    public boolean isAllowPlainFtp() {
        return allowPlainFtp;
    }

    public void setAllowPlainFtp(boolean allowPlainFtp) {
        this.allowPlainFtp = allowPlainFtp;
    }

    /**
     * Path of a trust store with the certificates (CA or server) that the server certificate must chain to.
     * Without it the JVM's default trust store ({@code cacerts}, or {@code javax.net.ssl.trustStore}) decides.
     */
    public String getTrustStore() {
        return trustStore;
    }

    public void setTrustStore(String trustStore) {
        this.trustStore = blankToNull(trustStore);
    }

    public String getTrustStorePassword() {
        return trustStorePassword;
    }

    public void setTrustStorePassword(String trustStorePassword) {
        this.trustStorePassword =
                trustStorePassword == null || trustStorePassword.isEmpty() ? null : trustStorePassword;
    }

    /** Type of the trust store file: {@code PKCS12} (default) or {@code JKS}. */
    public String getTrustStoreType() {
        return trustStoreType;
    }

    public void setTrustStoreType(String trustStoreType) {
        this.trustStoreType = blankToNull(trustStoreType);
    }

    /** {@code true} (default): the certificate must be valid for {@code host}. {@code false}: only the chain is checked. */
    public boolean isVerifyHostname() {
        return verifyHostname;
    }

    public void setVerifyHostname(boolean verifyHostname) {
        this.verifyHostname = verifyHostname;
    }

    /**
     * The TLS protocol versions offered, a comma-separated list of {@code TLSv1.3} and {@code TLSv1.2} (default
     * {@code TLSv1.3,TLSv1.2}). The data connections of a transfer resume the TLS session of the control connection
     * (some servers insist on it); with TLS 1.3 the JDK uses every session ticket once, so a server that sends few
     * tickets can refuse later data connections of one session, and {@code TLSv1.2} alone avoids that.
     */
    public String getTlsProtocols() {
        return tlsProtocols;
    }

    public void setTlsProtocols(String tlsProtocols) {
        this.tlsProtocols = blankToNull(tlsProtocols);
    }

    /** The versions of {@link #getTlsProtocols()} as the names the JDK knows. */
    public String[] tlsProtocolNames() {
        String value = getTlsProtocols();
        if (value == null) {
            throw new FtpConnectorException("tls-protocols must not be blank");
        }
        String[] names = value.split("\\s*,\\s*");
        for (String name : names) {
            if (!name.equals("TLSv1.3") && !name.equals("TLSv1.2")) {
                throw new FtpConnectorException(
                        "tls-protocols must list TLSv1.3 and/or TLSv1.2, separated by commas, but contains '" + name
                                + "'");
            }
        }
        return names;
    }

    /** {@code true} (default): passive mode, the client opens the data connections. {@code false}: active mode. */
    public boolean isPassiveMode() {
        return passiveMode;
    }

    public void setPassiveMode(boolean passiveMode) {
        this.passiveMode = passiveMode;
    }

    /**
     * {@code true} (default): list directories and read metadata with {@code MLSD}/{@code MLST} (RFC 3659) when the
     * server advertises them. {@code false}, or a server without them: the {@code LIST} command, whose listing format is
     * parsed by the {@link #getSystemKey() system type} and whose times are only exact to the minute.
     */
    public boolean isMlsd() {
        return mlsd;
    }

    public void setMlsd(boolean mlsd) {
        this.mlsd = mlsd;
    }

    /**
     * The listing format of {@code LIST} output, for example {@code UNIX} or {@code NT}; only used when {@code MLSD}
     * is not. Without it the server's {@code SYST} reply decides.
     */
    public String getSystemKey() {
        return systemKey;
    }

    public void setSystemKey(String systemKey) {
        this.systemKey = blankToNull(systemKey);
    }

    /** Time zone id (for example {@code UTC}, {@code Europe/Berlin}) of the times in {@code LIST} output. */
    public String getServerTimeZone() {
        return serverTimeZone;
    }

    public void setServerTimeZone(String serverTimeZone) {
        this.serverTimeZone = blankToNull(serverTimeZone);
    }

    /** Character set of the control connection, so of file names; {@code UTF-8} by default. */
    public String getControlEncoding() {
        return controlEncoding;
    }

    public void setControlEncoding(String controlEncoding) {
        this.controlEncoding = blankToNull(controlEncoding);
    }

    /** Time to establish the TCP connection. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** A connection (control or data) that sees no traffic for this long fails; bounds a stalled transfer. */
    public Duration getOperationTimeout() {
        return operationTimeout;
    }

    public void setOperationTimeout(Duration operationTimeout) {
        this.operationTimeout = operationTimeout;
    }

    /** The longest a whole call (one session) may take, default {@code PT10M}; at least {@code operation-timeout}, at most {@code PT24H}. */
    public Duration getCallTimeout() {
        return callTimeout;
    }

    public void setCallTimeout(Duration callTimeout) {
        this.callTimeout = callTimeout;
    }

    /** Largest file {@code ftp-get} loads, in bytes; larger files fail the call. */
    public long getMaxDownloadBytes() {
        return maxDownloadBytes;
    }

    public void setMaxDownloadBytes(long maxDownloadBytes) {
        this.maxDownloadBytes = maxDownloadBytes;
    }

    /** Largest number of entries one {@code ftp-list} returns. */
    public int getMaxListEntries() {
        return maxListEntries;
    }

    public void setMaxListEntries(int maxListEntries) {
        this.maxListEntries = maxListEntries;
    }

    /**
     * Most lines read from the server for one directory, whatever filter applies afterwards; a larger directory fails
     * the call. Bounds the memory a server can make a call use.
     */
    public int getMaxDirectoryEntries() {
        return maxDirectoryEntries;
    }

    public void setMaxDirectoryEntries(int maxDirectoryEntries) {
        this.maxDirectoryEntries = maxDirectoryEntries;
    }

    /**
     * An independent copy of all settings, secrets included; for the server's own use only. Every value
     * is read through its getter, so a subclass that overrides a getter (a vault lookup, say) is honoured.
     */
    FtpServerConfig copy() {
        FtpServerConfig copy = copyWithoutSecrets();
        copy.setPassword(getPassword());
        copy.setTrustStorePassword(getTrustStorePassword());
        return copy;
    }

    /**
     * An independent copy without {@code password} and {@code trustStorePassword}. The secret getters are not
     * called, so a lookup behind them does not run for the public view.
     */
    FtpServerConfig copyWithoutSecrets() {
        FtpServerConfig copy = new FtpServerConfig();
        copy.setHost(getHost());
        copy.setPort(getPort());
        copy.setUsername(getUsername());
        copy.setSecurity(getSecurity());
        copy.setAllowPlainFtp(isAllowPlainFtp());
        copy.setTrustStore(getTrustStore());
        copy.setTrustStoreType(getTrustStoreType());
        copy.setVerifyHostname(isVerifyHostname());
        copy.setTlsProtocols(getTlsProtocols());
        copy.setPassiveMode(isPassiveMode());
        copy.setMlsd(isMlsd());
        copy.setSystemKey(getSystemKey());
        copy.setServerTimeZone(getServerTimeZone());
        copy.setControlEncoding(getControlEncoding());
        copy.setConnectTimeout(getConnectTimeout());
        copy.setOperationTimeout(getOperationTimeout());
        copy.setCallTimeout(getCallTimeout());
        copy.setMaxDownloadBytes(getMaxDownloadBytes());
        copy.setMaxListEntries(getMaxListEntries());
        copy.setMaxDirectoryEntries(getMaxDirectoryEntries());
        return copy;
    }

    /** Checks the configuration; throws {@link FtpConnectorException} naming the server and the problem. */
    void validate(String serverName) {
        String where = "FTP server '" + serverName + "': ";
        String host = getHost();
        int port = getPort();
        Security security = getSecurity();
        String trustStore = getTrustStore();
        long maxDownloadBytes = getMaxDownloadBytes();
        if (host == null) {
            throw new FtpConnectorException(where + "host is required");
        }
        if (port < 0 || port > 65535) {
            throw new FtpConnectorException(
                    where + "port must be between 1 and 65535 (0 for the default), was " + port);
        }
        if (getUsername() == null) {
            throw new FtpConnectorException(where + "username is required");
        }
        if (getPassword() == null) {
            throw new FtpConnectorException(
                    where + "password is required (for an anonymous login give an e-mail address)");
        }
        if (security == null) {
            throw new FtpConnectorException(where + "security must be EXPLICIT_TLS, IMPLICIT_TLS or NONE");
        }
        if (security == Security.NONE) {
            if (!isAllowPlainFtp()) {
                throw new FtpConnectorException(where
                        + "security NONE sends the user name, the password and every file unencrypted; set "
                        + "allow-plain-ftp=true to accept that, or use EXPLICIT_TLS or IMPLICIT_TLS");
            }
            if (trustStore != null || !isVerifyHostname()) {
                throw new FtpConnectorException(where
                        + "trust-store and verify-hostname are TLS settings and have no effect with security NONE");
            }
        } else {
            if (isAllowPlainFtp()) {
                throw new FtpConnectorException(where
                        + "allow-plain-ftp is set but security is " + security + ": remove allow-plain-ftp, it only "
                        + "applies to security NONE");
            }
            try {
                tlsProtocolNames();
            } catch (FtpConnectorException e) {
                throw new FtpConnectorException(where + e.getMessage(), e);
            }
            if (trustStore == null && (getTrustStorePassword() != null)) {
                throw new FtpConnectorException(where + "trust-store-password requires trust-store");
            }
            if (trustStore != null) {
                Path file = Path.of(trustStore);
                if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
                    throw new FtpConnectorException(
                            where + "trust-store file '" + trustStore + "' does not exist or is not readable");
                }
                String type = getTrustStoreType();
                if (type == null || !(type.equalsIgnoreCase("PKCS12") || type.equalsIgnoreCase("JKS"))) {
                    throw new FtpConnectorException(where + "trust-store-type must be PKCS12 or JKS, was " + type);
                }
            }
        }
        if (getControlEncoding() == null || !java.nio.charset.Charset.isSupported(getControlEncoding())) {
            throw new FtpConnectorException(
                    where + "control-encoding '" + getControlEncoding() + "' is not a supported character set");
        }
        String zone = getServerTimeZone();
        try {
            if (zone == null) {
                throw new FtpConnectorException(where + "server-time-zone must not be blank");
            }
            ZoneId.of(zone);
        } catch (DateTimeException e) {
            throw new FtpConnectorException(where + "server-time-zone '" + zone + "' is not a time zone id", e);
        }
        if (maxDownloadBytes <= 0 || maxDownloadBytes > MAX_DOWNLOAD_BYTES_CEILING) {
            throw new FtpConnectorException(where + "max-download-bytes must be between 1 and "
                    + MAX_DOWNLOAD_BYTES_CEILING + ", was " + maxDownloadBytes);
        }
        if (getMaxListEntries() < 1) {
            throw new FtpConnectorException(where + "max-list-entries must be positive, was " + getMaxListEntries());
        }
        if (getMaxDirectoryEntries() < 1) {
            throw new FtpConnectorException(
                    where + "max-directory-entries must be positive, was " + getMaxDirectoryEntries());
        }
        checkPositive(where, "connect-timeout", getConnectTimeout());
        checkPositive(where, "operation-timeout", getOperationTimeout());
        checkPositive(where, "call-timeout", getCallTimeout());
        if (getCallTimeout().compareTo(getOperationTimeout()) < 0
                || getCallTimeout().compareTo(MAX_CALL_TIMEOUT) > 0) {
            throw new FtpConnectorException(
                    where + "call-timeout must be at least operation-timeout and at most " + MAX_CALL_TIMEOUT);
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new FtpConnectorException(where + property + " must be a positive duration, was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "FtpServerConfig[host=" + host + ", port=" + effectivePort() + ", username=" + username + ", security="
                + security + ", passive=" + passiveMode + "]";
    }
}

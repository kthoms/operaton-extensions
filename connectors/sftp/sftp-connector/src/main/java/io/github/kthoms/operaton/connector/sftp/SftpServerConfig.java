/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Configuration of one named SFTP server. A plain mutable bean so it binds from Spring Boot
 * properties, XML or code; {@link SftpServer} copies it when the server is registered and validates
 * the copy, so a later change to this object has no effect. The copy reads every setting, secrets
 * included, through the getters exactly once, at that moment: a subclass may override a getter (a
 * vault lookup, say), but the value is not looked up again, so to rotate a secret restart the
 * engine or application, or register the server again. The secrets ({@code password}, {@code privateKey}, {@code privateKeyPassphrase}) are
 * never part of {@link #toString()}, of an exception message or of a log line, and a call cannot
 * supply or override any connection setting.
 *
 * <p>Host key verification is on by default and needs a trust anchor: either {@code
 * hostKeyFingerprint} (a pinned key) or {@code knownHosts} (an OpenSSH {@code known_hosts} file).
 * A server that has neither is refused at startup unless {@code strictHostKeyChecking} is set to
 * {@code false}, which accepts any host key and is meant for tests only.
 */
public class SftpServerConfig {

    /** Default limit for {@code sftp-get} and for inbound file variables: 10 MiB. */
    public static final long DEFAULT_MAX_DOWNLOAD_BYTES = 10L * 1024 * 1024;

    /** The largest limit that can be configured; downloads are held in a byte array. */
    public static final long MAX_DOWNLOAD_BYTES_CEILING = Integer.MAX_VALUE - 16L;

    /** Default cap of the entries one listing returns. */
    public static final int DEFAULT_MAX_LIST_ENTRIES = 10_000;

    private static final Pattern FINGERPRINT =
            Pattern.compile("(SHA256:[A-Za-z0-9+/]{43}=?|MD5:([0-9a-fA-F]{2}:){15}[0-9a-fA-F]{2})");

    private String host;
    private int port = 22;
    private String username;
    private String password;
    private String privateKey;
    private String privateKeyPassphrase;
    private String knownHosts;
    private String hostKeyFingerprint;
    private boolean strictHostKeyChecking = true;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration authTimeout = Duration.ofSeconds(15);
    private Duration operationTimeout = Duration.ofSeconds(60);
    private long maxDownloadBytes = DEFAULT_MAX_DOWNLOAD_BYTES;
    private int maxListEntries = DEFAULT_MAX_LIST_ENTRIES;

    /** Host name or address of the server. */
    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = blankToNull(host);
    }

    /** TCP port; 22 by default. */
    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = blankToNull(username);
    }

    /** Password authentication. May be combined with a private key (the key is tried first). */
    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password == null || password.isEmpty() ? null : password;
    }

    /**
     * Public key authentication: the private key either as PEM text (it starts with {@code
     * -----BEGIN}) or as the path of a key file. OpenSSH and PKCS#8 formats; encrypted keys need
     * {@code privateKeyPassphrase} and the optional Bouncy Castle libraries on the class path.
     */
    public String getPrivateKey() {
        return privateKey;
    }

    public void setPrivateKey(String privateKey) {
        this.privateKey = blankToNull(privateKey);
    }

    public String getPrivateKeyPassphrase() {
        return privateKeyPassphrase;
    }

    public void setPrivateKeyPassphrase(String privateKeyPassphrase) {
        this.privateKeyPassphrase =
                privateKeyPassphrase == null || privateKeyPassphrase.isEmpty() ? null : privateKeyPassphrase;
    }

    /**
     * Path of an OpenSSH {@code known_hosts} file (plain or hashed host entries). A host key that
     * differs from its entry is always refused; an unknown host is refused while {@code
     * strictHostKeyChecking} is on.
     */
    public String getKnownHosts() {
        return knownHosts;
    }

    public void setKnownHosts(String knownHosts) {
        this.knownHosts = blankToNull(knownHosts);
    }

    /**
     * The expected host key as an OpenSSH fingerprint: {@code SHA256:<base64>} (the output of
     * {@code ssh-keygen -lf}) or the legacy {@code MD5:aa:bb:...}. A different key is always refused.
     */
    public String getHostKeyFingerprint() {
        return hostKeyFingerprint;
    }

    public void setHostKeyFingerprint(String hostKeyFingerprint) {
        this.hostKeyFingerprint = blankToNull(hostKeyFingerprint);
    }

    /** {@code true} (default): the host key must be known. {@code false}: accept new host keys. */
    public boolean isStrictHostKeyChecking() {
        return strictHostKeyChecking;
    }

    public void setStrictHostKeyChecking(boolean strictHostKeyChecking) {
        this.strictHostKeyChecking = strictHostKeyChecking;
    }

    /** Time to establish the TCP connection and the SSH transport. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Time to authenticate. */
    public Duration getAuthTimeout() {
        return authTimeout;
    }

    public void setAuthTimeout(Duration authTimeout) {
        this.authTimeout = authTimeout;
    }

    /** A connection that sees no traffic for this long is closed; bounds a stalled transfer. */
    public Duration getOperationTimeout() {
        return operationTimeout;
    }

    public void setOperationTimeout(Duration operationTimeout) {
        this.operationTimeout = operationTimeout;
    }

    /** Largest file {@code sftp-get} loads, in bytes; larger files fail the call. */
    public long getMaxDownloadBytes() {
        return maxDownloadBytes;
    }

    public void setMaxDownloadBytes(long maxDownloadBytes) {
        this.maxDownloadBytes = maxDownloadBytes;
    }

    /** Largest number of entries one {@code sftp-list} returns. */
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
    SftpServerConfig copy() {
        SftpServerConfig copy = new SftpServerConfig();
        copy.setHost(getHost());
        copy.setPort(getPort());
        copy.setUsername(getUsername());
        copy.setPassword(getPassword());
        copy.setPrivateKey(getPrivateKey());
        copy.setPrivateKeyPassphrase(getPrivateKeyPassphrase());
        copy.setKnownHosts(getKnownHosts());
        copy.setHostKeyFingerprint(getHostKeyFingerprint());
        copy.setStrictHostKeyChecking(isStrictHostKeyChecking());
        copy.setConnectTimeout(getConnectTimeout());
        copy.setAuthTimeout(getAuthTimeout());
        copy.setOperationTimeout(getOperationTimeout());
        copy.setMaxDownloadBytes(getMaxDownloadBytes());
        copy.setMaxListEntries(getMaxListEntries());
        return copy;
    }

    /**
     * An independent copy without {@code password}, {@code privateKey} and {@code privateKeyPassphrase}.
     * The secret getters are not called, so a lookup behind them does not run for the public view.
     */
    SftpServerConfig copyWithoutSecrets() {
        SftpServerConfig copy = new SftpServerConfig();
        copy.setHost(getHost());
        copy.setPort(getPort());
        copy.setUsername(getUsername());
        copy.setKnownHosts(getKnownHosts());
        copy.setHostKeyFingerprint(getHostKeyFingerprint());
        copy.setStrictHostKeyChecking(isStrictHostKeyChecking());
        copy.setConnectTimeout(getConnectTimeout());
        copy.setAuthTimeout(getAuthTimeout());
        copy.setOperationTimeout(getOperationTimeout());
        copy.setMaxDownloadBytes(getMaxDownloadBytes());
        copy.setMaxListEntries(getMaxListEntries());
        return copy;
    }

    /** Checks the configuration; throws {@link SftpConnectorException} naming the server and the problem. */
    void validate(String serverName) {
        String where = "SFTP server '" + serverName + "': ";
        String host = getHost();
        int port = getPort();
        String password = getPassword();
        String privateKey = getPrivateKey();
        String knownHosts = getKnownHosts();
        String hostKeyFingerprint = getHostKeyFingerprint();
        long maxDownloadBytes = getMaxDownloadBytes();
        int maxListEntries = getMaxListEntries();
        if (host == null) {
            throw new SftpConnectorException(where + "host is required");
        }
        if (port < 1 || port > 65535) {
            throw new SftpConnectorException(where + "port must be between 1 and 65535, was " + port);
        }
        if (getUsername() == null) {
            throw new SftpConnectorException(where + "username is required");
        }
        if (password == null && privateKey == null) {
            throw new SftpConnectorException(where + "set password or private-key");
        }
        if (getPrivateKeyPassphrase() != null && privateKey == null) {
            throw new SftpConnectorException(where + "private-key-passphrase requires private-key");
        }
        if (knownHosts != null && hostKeyFingerprint != null) {
            throw new SftpConnectorException(
                    where + "known-hosts and host-key-fingerprint are mutually exclusive, use one of them");
        }
        if (hostKeyFingerprint != null
                && !FINGERPRINT.matcher(hostKeyFingerprint).matches()) {
            throw new SftpConnectorException(where
                    + "host-key-fingerprint must look like 'SHA256:<base64>' (see ssh-keygen -lf) or 'MD5:aa:bb:...', was '"
                    + hostKeyFingerprint + "'");
        }
        if (knownHosts != null) {
            Path file = Path.of(knownHosts);
            if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
                throw new SftpConnectorException(
                        where + "known-hosts file '" + knownHosts + "' does not exist or is not readable");
            }
        }
        if (isStrictHostKeyChecking() && knownHosts == null && hostKeyFingerprint == null) {
            throw new SftpConnectorException(where
                    + "host key verification is on but there is nothing to verify against: set known-hosts or "
                    + "host-key-fingerprint (strict-host-key-checking=false disables the check and is for tests only)");
        }
        if (maxDownloadBytes <= 0 || maxDownloadBytes > MAX_DOWNLOAD_BYTES_CEILING) {
            throw new SftpConnectorException(where + "max-download-bytes must be between 1 and "
                    + MAX_DOWNLOAD_BYTES_CEILING + ", was " + maxDownloadBytes);
        }
        if (maxListEntries < 1) {
            throw new SftpConnectorException(where + "max-list-entries must be positive, was " + maxListEntries);
        }
        checkPositive(where, "connect-timeout", getConnectTimeout());
        checkPositive(where, "auth-timeout", getAuthTimeout());
        checkPositive(where, "operation-timeout", getOperationTimeout());
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new SftpConnectorException(where + property + " must be a positive duration, was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "SftpServerConfig[host=" + host + ", port=" + port + ", username=" + username + ", auth="
                + (privateKey != null ? "key" : "") + (privateKey != null && password != null ? "+" : "")
                + (password != null ? "password" : "") + ", hostKeyCheck="
                + (hostKeyFingerprint != null ? "fingerprint" : knownHosts != null ? "known-hosts" : "none")
                + ", strict=" + strictHostKeyChecking + "]";
    }
}

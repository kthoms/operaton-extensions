/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Configuration of one named SSH server. A plain mutable bean so it binds from Spring Boot
 * properties, XML or code. {@link SshServer} copies it through the getters and validates the copy
 * when the server is created: every setting, the secrets included, is read once then, so a subclass
 * that overrides a getter (for example to look the password up in a vault) is honoured, and later
 * changes to the object have no effect. The secrets ({@code password}, {@code privateKey}, {@code privateKeyPassphrase}) are
 * never part of {@link #toString()}, of an exception message or of a log line, and a call cannot
 * supply or override any connection setting.
 *
 * <p>Host key verification is mandatory: every server needs a trust anchor, either {@code
 * hostKeyFingerprint} (a pinned key) or {@code knownHosts} (an OpenSSH {@code known_hosts} file). A
 * server without one is refused at startup; there is no setting that accepts any host key.
 */
public class SshServerConfig {

    /**
     * Default {@code string-variable-limit}: 2000 characters. The delegate stores stdout and stderr
     * as string variables up to this length; Operaton's Oracle schema stores them in {@code
     * NVARCHAR2(2000)}, the other databases in {@code varchar(4000)}. Longer output is stored as a
     * JSON object value.
     */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** The largest {@code string-variable-limit}: 4000 characters, for databases other than Oracle. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    /** Default {@code max-output-bytes}: 65536 bytes (64 KiB) of stdout and of stderr, each. */
    public static final int DEFAULT_MAX_OUTPUT_BYTES = 65536;

    /** The largest {@code max-output-bytes}: 1048576 bytes (1 MiB), each of stdout and stderr. */
    public static final int MAX_MAX_OUTPUT_BYTES = 1048576;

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
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration authTimeout = Duration.ofSeconds(15);
    private Duration commandTimeout = Duration.ofMinutes(5);
    private Duration heartbeatInterval = Duration.ofSeconds(15);
    private int heartbeatMaxMissed = 3;
    private Integer maxOutputBytes;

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
     * -----BEGIN}) or as the path of a key file, optionally prefixed with {@code file:}. OpenSSH and PKCS#8 formats; an encrypted key needs
     * {@code privateKeyPassphrase}.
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
     * differs from its entry, and a host without an entry, are refused.
     */
    public String getKnownHosts() {
        return knownHosts;
    }

    public void setKnownHosts(String knownHosts) {
        this.knownHosts = blankToNull(knownHosts);
    }

    /**
     * The expected host key as an OpenSSH fingerprint: {@code SHA256:<base64>} (the output of
     * {@code ssh-keygen -lf}) or the legacy {@code MD5:aa:bb:...}. A different key is refused.
     */
    public String getHostKeyFingerprint() {
        return hostKeyFingerprint;
    }

    public void setHostKeyFingerprint(String hostKeyFingerprint) {
        this.hostKeyFingerprint = blankToNull(hostKeyFingerprint);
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

    /**
     * Longest time a command may run, from opening the channel until the server closed it. A
     * command that runs longer fails the call; a call's {@code timeout} can only shorten it.
     */
    public Duration getCommandTimeout() {
        return commandTimeout;
    }

    public void setCommandTimeout(Duration commandTimeout) {
        this.commandTimeout = commandTimeout;
    }

    /**
     * How often an SSH keepalive request ({@code keepalive@openssh.com}) is sent on a connection while a
     * command runs; {@code PT15S} by default, {@code PT0S} switches the heartbeat off. It is how a silent network
     * partition (the connection never closes, nothing arrives) is found before the command timeout.
     */
    public Duration getHeartbeatInterval() {
        return heartbeatInterval;
    }

    public void setHeartbeatInterval(Duration heartbeatInterval) {
        this.heartbeatInterval = heartbeatInterval;
    }

    /**
     * How many keepalive requests may stay unanswered before the connection is closed and the command fails;
     * 3 by default. The partition is found after about {@code heartbeat-interval * (heartbeat-max-missed + 1)}.
     */
    public int getHeartbeatMaxMissed() {
        return heartbeatMaxMissed;
    }

    public void setHeartbeatMaxMissed(int heartbeatMaxMissed) {
        this.heartbeatMaxMissed = heartbeatMaxMissed;
    }

    /**
     * Largest stdout, and largest stderr, a command may write, in bytes; more fails the call and
     * nothing is truncated. {@code null} (the default) means {@value #DEFAULT_MAX_OUTPUT_BYTES}; the
     * largest allowed value is {@value #MAX_MAX_OUTPUT_BYTES}. It is independent of the {@code
     * string-variable-limit}: output longer than that is stored as a JSON object value by the
     * delegate. A call's {@code maxOutputBytes} can only lower it.
     */
    public Integer getMaxOutputBytes() {
        return maxOutputBytes;
    }

    public void setMaxOutputBytes(Integer maxOutputBytes) {
        this.maxOutputBytes = maxOutputBytes;
    }

    /** Checks the configuration; throws {@link SshConnectorException} naming the server and the problem. */
    void validate(String serverName) {
        String where = "SSH server '" + serverName + "': ";
        if (getHost() == null) {
            throw new SshConnectorException(where + "host is required");
        }
        if (getPort() < 1 || getPort() > 65535) {
            throw new SshConnectorException(where + "port must be between 1 and 65535, was " + getPort());
        }
        if (getUsername() == null) {
            throw new SshConnectorException(where + "username is required");
        }
        if (getPassword() == null && getPrivateKey() == null) {
            throw new SshConnectorException(where + "set password or private-key");
        }
        if (getPrivateKeyPassphrase() != null && getPrivateKey() == null) {
            throw new SshConnectorException(where + "private-key-passphrase requires private-key");
        }
        if (getKnownHosts() != null && getHostKeyFingerprint() != null) {
            throw new SshConnectorException(
                    where + "known-hosts and host-key-fingerprint are mutually exclusive, use one of them");
        }
        if (getKnownHosts() == null && getHostKeyFingerprint() == null) {
            throw new SshConnectorException(where
                    + "host key verification is mandatory: set known-hosts (an OpenSSH known_hosts file) or "
                    + "host-key-fingerprint (ssh-keygen -lf <host key>)");
        }
        if (getHostKeyFingerprint() != null
                && !FINGERPRINT.matcher(getHostKeyFingerprint()).matches()) {
            throw new SshConnectorException(where
                    + "host-key-fingerprint must look like 'SHA256:<base64>' (see ssh-keygen -lf) or 'MD5:aa:bb:...', was '"
                    + getHostKeyFingerprint() + "'");
        }
        if (getKnownHosts() != null) {
            if (!isReadableFile(getKnownHosts())) {
                throw new SshConnectorException(
                        where + "known-hosts file '" + getKnownHosts() + "' does not exist or is not readable");
            }
        }
        Integer cap = getMaxOutputBytes();
        if (cap != null && (cap < 1 || cap > MAX_MAX_OUTPUT_BYTES)) {
            throw new SshConnectorException(
                    where + "max-output-bytes must be between 1 and " + MAX_MAX_OUTPUT_BYTES + ", was " + cap);
        }
        checkPositive(where, "connect-timeout", getConnectTimeout());
        checkPositive(where, "auth-timeout", getAuthTimeout());
        checkPositive(where, "command-timeout", getCommandTimeout());
        Duration heartbeat = getHeartbeatInterval();
        if (heartbeat == null
                || heartbeat.isNegative()
                || (!heartbeat.isZero() && heartbeat.compareTo(Duration.ofMillis(1)) < 0)) {
            throw new SshConnectorException(
                    where + "heartbeat-interval must be zero (heartbeat off) or at least 1 ms, was " + heartbeat);
        }
        if (!heartbeat.isZero() && getHeartbeatMaxMissed() < 1) {
            throw new SshConnectorException(
                    where + "heartbeat-max-missed must be at least 1, was " + getHeartbeatMaxMissed());
        }
    }

    /** A copy with the same values, so the caller's object can change without affecting a server. */
    SshServerConfig copy() {
        // through the getters, so a subclass that looks a value up (a vault, the environment) is honoured
        SshServerConfig copy = new SshServerConfig();
        copy.setHost(getHost());
        copy.setPort(getPort());
        copy.setUsername(getUsername());
        copy.setPassword(getPassword());
        copy.setPrivateKey(getPrivateKey());
        copy.setPrivateKeyPassphrase(getPrivateKeyPassphrase());
        copy.setKnownHosts(getKnownHosts());
        copy.setHostKeyFingerprint(getHostKeyFingerprint());
        copy.setConnectTimeout(getConnectTimeout());
        copy.setAuthTimeout(getAuthTimeout());
        copy.setCommandTimeout(getCommandTimeout());
        copy.setHeartbeatInterval(getHeartbeatInterval());
        copy.setHeartbeatMaxMissed(getHeartbeatMaxMissed());
        copy.setMaxOutputBytes(getMaxOutputBytes());
        return copy;
    }

    /** Checks a {@code string-variable-limit}; throws {@link SshConnectorException} when it is out of range. */
    static void checkStringVariableLimit(int stringVariableLimit) {
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new SshConnectorException("string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT
                    + ", was " + stringVariableLimit + ". " + stringVariableLimitReason());
        }
    }

    /** Why the limit is bounded; part of the message. */
    static String stringVariableLimitReason() {
        return "Operaton stores a string variable in at most 2000 characters on Oracle and 4000 on the other "
                + "databases; the default limit is 2000, raise it to 4000 only without Oracle";
    }

    /** A path that is a readable regular file; an invalid path (a NUL character) is not. */
    private static boolean isReadableFile(String path) {
        Path file;
        try {
            file = Path.of(path);
        } catch (InvalidPathException e) {
            return false;
        }
        return Files.isRegularFile(file) && Files.isReadable(file);
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new SshConnectorException(where + property + " must be a positive duration, was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "SshServerConfig[host=" + host + ", port=" + port + ", username=" + username + ", auth="
                + (privateKey != null ? "key" : "") + (privateKey != null && password != null ? "+" : "")
                + (password != null ? "password" : "") + ", hostKeyCheck="
                + (hostKeyFingerprint != null ? "fingerprint" : knownHosts != null ? "known-hosts" : "none") + "]";
    }
}

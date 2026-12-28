/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import java.time.Duration;

/**
 * Configuration of one named Git repository: the remote, its credentials, the author identity and
 * the bounds of every call. A plain mutable bean so it binds from Spring Boot properties, XML or
 * code. {@link GitRepository} copies it through the getters and validates the copy when the
 * repository is created: every setting, the secrets included, is read once then, so a subclass that
 * overrides a getter (for example to look the token up in a vault) is honoured and later changes
 * have no effect. The secrets ({@code token}, {@code sshPrivateKey}, {@code sshPrivateKeyPassphrase})
 * are never part of {@link #toString()}, of an exception message or of a log line, and a call cannot
 * supply or override any setting of this class.
 *
 * <p>The remote is {@code https://}, {@code http://} to a loopback IP literal only, or {@code ssh://}.
 * A {@code file://} URL or a local path is accepted only with {@code allowLocalRemote}, and an {@code
 * ext::} remote never. An {@code ssh://} remote needs a trust anchor for the host key, either {@code
 * hostKeyFingerprint} or {@code knownHosts}; there is no setting that accepts any host key.
 */
public class GitRepositoryConfig {

    /** Default {@code timeout}: connect and idle-read timeout of one network exchange, 30 seconds. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    /** Default {@code operation-timeout}: deadline of one fetch or push, 5 minutes. */
    public static final Duration DEFAULT_OPERATION_TIMEOUT = Duration.ofMinutes(5);

    /** Default {@code clone-depth}: history depth of a clone, 50 commits. */
    public static final int DEFAULT_CLONE_DEPTH = 50;

    /** Default {@code max-clone-depth}: the deepest history a call may ask for, 1000 commits. */
    public static final int DEFAULT_MAX_CLONE_DEPTH = 1000;

    /** The largest {@code max-clone-depth}: 100000 commits. */
    public static final int LIMIT_MAX_CLONE_DEPTH = 100_000;

    /** Default {@code max-clone-bytes}: 256 MiB of repository data and working tree. */
    public static final long DEFAULT_MAX_CLONE_BYTES = 256L * 1024 * 1024;

    /** The smallest {@code max-clone-bytes}: 1 MiB. */
    public static final long MIN_MAX_CLONE_BYTES = 1024L * 1024;

    /** The largest {@code max-clone-bytes}: 16 GiB. */
    public static final long LIMIT_MAX_CLONE_BYTES = 16L * 1024 * 1024 * 1024;

    /** Default {@code max-files}: 10000 files in a working tree. */
    public static final int DEFAULT_MAX_FILES = 10_000;

    /** The largest {@code max-files}: 1000000. */
    public static final int LIMIT_MAX_FILES = 1_000_000;

    /** Default {@code max-file-bytes}: 1 MiB per file read or written. */
    public static final int DEFAULT_MAX_FILE_BYTES = 1024 * 1024;

    /** The largest {@code max-file-bytes}: 16 MiB. */
    public static final int LIMIT_MAX_FILE_BYTES = 16 * 1024 * 1024;

    /** Default {@code max-log-entries}: 100 commits per {@code git-log} call. */
    public static final int DEFAULT_MAX_LOG_ENTRIES = 100;

    /** The largest {@code max-log-entries}: 1000. */
    public static final int LIMIT_MAX_LOG_ENTRIES = 1000;

    /** Default {@code max-message-length}: 4096 characters of a commit or tag message. */
    public static final int DEFAULT_MAX_MESSAGE_LENGTH = 4096;

    /** The largest {@code max-message-length}: 65536 characters. */
    public static final int LIMIT_MAX_MESSAGE_LENGTH = 65_536;

    private String url;
    private String username = "git";
    private String token;
    private String sshPrivateKey;
    private String sshPrivateKeyPassphrase;
    private String knownHosts;
    private String hostKeyFingerprint;
    private String authorName;
    private String authorEmail;
    private boolean allowLocalRemote;
    private Duration timeout = DEFAULT_TIMEOUT;
    private Duration operationTimeout = DEFAULT_OPERATION_TIMEOUT;
    private int cloneDepth = DEFAULT_CLONE_DEPTH;
    private int maxCloneDepth = DEFAULT_MAX_CLONE_DEPTH;
    private long maxCloneBytes = DEFAULT_MAX_CLONE_BYTES;
    private int maxFiles = DEFAULT_MAX_FILES;
    private int maxFileBytes = DEFAULT_MAX_FILE_BYTES;
    private int maxLogEntries = DEFAULT_MAX_LOG_ENTRIES;
    private int maxMessageLength = DEFAULT_MAX_MESSAGE_LENGTH;

    /** The remote URL: {@code https://}, {@code ssh://}, or {@code http://} to a loopback address. No credentials in it. */
    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = blankToNull(url);
    }

    /** The user name sent with the token over HTTPS; {@code git} by default (most servers ignore it). */
    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = blankToNull(username);
    }

    /** The access token, sent as the HTTP basic password. Never defaulted, never logged. */
    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token == null || token.isEmpty() ? null : token;
    }

    /**
     * Public key authentication for {@code ssh://}: the private key as PEM text (it starts with
     * {@code -----BEGIN}) or the path of a key file, optionally prefixed with {@code file:}.
     */
    public String getSshPrivateKey() {
        return sshPrivateKey;
    }

    public void setSshPrivateKey(String sshPrivateKey) {
        this.sshPrivateKey = blankToNull(sshPrivateKey);
    }

    /** The passphrase of an encrypted {@code sshPrivateKey}. */
    public String getSshPrivateKeyPassphrase() {
        return sshPrivateKeyPassphrase;
    }

    public void setSshPrivateKeyPassphrase(String sshPrivateKeyPassphrase) {
        this.sshPrivateKeyPassphrase =
                sshPrivateKeyPassphrase == null || sshPrivateKeyPassphrase.isEmpty() ? null : sshPrivateKeyPassphrase;
    }

    /** An OpenSSH {@code known_hosts} file that holds the server's host key. Exclusive with {@code hostKeyFingerprint}. */
    public String getKnownHosts() {
        return knownHosts;
    }

    public void setKnownHosts(String knownHosts) {
        this.knownHosts = blankToNull(knownHosts);
    }

    /** A pinned host key, {@code SHA256:<base64>} (as {@code ssh-keygen -lf} prints it). Exclusive with {@code knownHosts}. */
    public String getHostKeyFingerprint() {
        return hostKeyFingerprint;
    }

    public void setHostKeyFingerprint(String hostKeyFingerprint) {
        this.hostKeyFingerprint = blankToNull(hostKeyFingerprint);
    }

    /** The name of the author and committer of commits and tags. Required by every operation that commits or tags. */
    public String getAuthorName() {
        return authorName;
    }

    public void setAuthorName(String authorName) {
        this.authorName = blankToNull(authorName);
    }

    /** The e-mail address of the author and committer. Required together with {@code authorName}. */
    public String getAuthorEmail() {
        return authorEmail;
    }

    public void setAuthorEmail(String authorEmail) {
        this.authorEmail = blankToNull(authorEmail);
    }

    /**
     * Accepts a {@code file://} URL or an absolute local path as the remote. Off by default: such a
     * remote reads from and writes to the engine host's file system.
     */
    public boolean isAllowLocalRemote() {
        return allowLocalRemote;
    }

    public void setAllowLocalRemote(boolean allowLocalRemote) {
        this.allowLocalRemote = allowLocalRemote;
    }

    /** Connect and idle-read timeout of one network exchange, 1 second to 10 minutes; 30 seconds by default. */
    public Duration getTimeout() {
        return timeout;
    }

    public void setTimeout(Duration timeout) {
        this.timeout = timeout;
    }

    /** Deadline of one fetch or push, at least {@code timeout} and at most one hour; 5 minutes by default. */
    public Duration getOperationTimeout() {
        return operationTimeout;
    }

    public void setOperationTimeout(Duration operationTimeout) {
        this.operationTimeout = operationTimeout;
    }

    /** History depth of a clone when the call names none, 1 to {@code maxCloneDepth}; 50 by default. */
    public int getCloneDepth() {
        return cloneDepth;
    }

    public void setCloneDepth(int cloneDepth) {
        this.cloneDepth = cloneDepth;
    }

    /** The deepest history a call may ask for, 1 to 100000; 1000 by default. */
    public int getMaxCloneDepth() {
        return maxCloneDepth;
    }

    public void setMaxCloneDepth(int maxCloneDepth) {
        this.maxCloneDepth = maxCloneDepth;
    }

    /** Bytes of repository data and working tree a clone or pull may occupy, 1 MiB to 16 GiB; 256 MiB by default. */
    public long getMaxCloneBytes() {
        return maxCloneBytes;
    }

    public void setMaxCloneBytes(long maxCloneBytes) {
        this.maxCloneBytes = maxCloneBytes;
    }

    /** Files a working tree may hold, 1 to 1000000; 10000 by default. */
    public int getMaxFiles() {
        return maxFiles;
    }

    public void setMaxFiles(int maxFiles) {
        this.maxFiles = maxFiles;
    }

    /** Bytes of one file that {@code git-read-file} returns or {@code git-write-file} writes, 1 to 16 MiB; 1 MiB by default. */
    public int getMaxFileBytes() {
        return maxFileBytes;
    }

    public void setMaxFileBytes(int maxFileBytes) {
        this.maxFileBytes = maxFileBytes;
    }

    /** Commits one {@code git-log} call returns, 1 to 1000; 100 by default. */
    public int getMaxLogEntries() {
        return maxLogEntries;
    }

    public void setMaxLogEntries(int maxLogEntries) {
        this.maxLogEntries = maxLogEntries;
    }

    /** Characters of a commit or tag message, 1 to 65536; 4096 by default. */
    public int getMaxMessageLength() {
        return maxMessageLength;
    }

    public void setMaxMessageLength(int maxMessageLength) {
        this.maxMessageLength = maxMessageLength;
    }

    /** The settings without the secrets. */
    @Override
    public String toString() {
        return "GitRepositoryConfig[authentication="
                + (sshPrivateKey != null ? "ssh-key" : token != null ? "token" : "none")
                + ", allowLocalRemote=" + allowLocalRemote + ", timeout=" + timeout + ", operationTimeout="
                + operationTimeout + "]";
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}

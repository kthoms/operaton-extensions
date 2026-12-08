/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.config.hosts.HostConfigEntryResolver;
import org.apache.sshd.client.keyverifier.AcceptAllServerKeyVerifier;
import org.apache.sshd.client.keyverifier.KnownHostsServerKeyVerifier;
import org.apache.sshd.client.keyverifier.RejectAllServerKeyVerifier;
import org.apache.sshd.client.keyverifier.ServerKeyVerifier;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.NamedResource;
import org.apache.sshd.common.config.keys.FilePasswordProvider;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.keyprovider.KeyIdentityProvider;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.apache.sshd.core.CoreModuleProperties;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One configured SFTP server: validated settings, the parsed private key and a long-lived SSH
 * client that is shared by all calls. A call {@linkplain #open() opens} its own connection, so
 * concurrent use from the job executor is safe; the connection is closed when the {@link
 * SftpSession} is.
 *
 * <p>The host key is verified before any credential is sent. Nothing of the operating-system
 * user's SSH setup is used: not {@code ~/.ssh/config} (its {@code HostName}, {@code Port}, {@code
 * User}, {@code IdentityFile} or {@code ProxyJump}), not the default keys in {@code ~/.ssh} and
 * not an SSH agent. Only the configured {@code host}, {@code port}, {@code username}, {@code
 * known-hosts} file, {@code host-key-fingerprint}, {@code password} and {@code private-key} are
 * used.
 *
 * <p>The configuration is copied when the server is created, so a later change to the object that
 * was passed in has no effect; {@link #config()} returns a copy without the secrets.
 *
 * <p>Thread-safe. Call {@link #close()} to stop the SSH client's threads.
 */
public final class SftpServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SftpServer.class);

    private static final int CONNECT_ATTEMPTS = 3;
    private static final long RETRY_PAUSE_MILLIS = 500;

    private final String name;
    private final SftpServerConfig config;
    private final List<KeyPair> keyPairs;
    private final SshClient client;
    private volatile boolean closed;

    /**
     * @param name the name of the server, used in messages
     * @param config the settings; copied and validated here, later changes to it have no effect
     * @throws SftpConnectorException for invalid settings or an unreadable private key
     */
    public SftpServer(String name, SftpServerConfig config) {
        this.name = name;
        this.config = Objects.requireNonNull(config, "config").copy();
        this.config.validate(name);
        this.keyPairs = loadKeys(name, this.config);
        this.client = SshClient.setUpDefaultClient();
        client.setServerKeyVerifier(new HostKeyVerifier(name, this.config));
        // only the configured host, port, user and credentials are used. MINA's defaults would read
        // ~/.ssh/config of the OS user on every connect (HostName, Port, User, IdentityFile and
        // ProxyJump override the configuration, IdentityFile keys are offered) and use an SSH agent
        // when an agent factory is set
        client.setHostConfigEntryResolver(HostConfigEntryResolver.EMPTY);
        client.setKeyIdentityProvider(KeyIdentityProvider.EMPTY_KEYS_PROVIDER);
        client.setAgentFactory(null);
        CoreModuleProperties.IDLE_TIMEOUT.set(client, this.config.getOperationTimeout());
    }

    public String name() {
        return name;
    }

    /**
     * The settings of this server as a new copy without the secrets ({@code password}, {@code
     * privateKey}, {@code privateKeyPassphrase}); changing the copy does not change the server.
     */
    public SftpServerConfig config() {
        return config.copyWithoutSecrets();
    }

    /** The validated settings the server uses, secrets included; never handed out of the package. */
    SftpServerConfig settings() {
        return config;
    }

    /**
     * Connects, verifies the host key, authenticates and opens the SFTP subsystem. A transport
     * failure is retried up to three times; a rejected host key or credential is not.
     *
     * @throws SftpHostKeyException when the host key is not trusted
     * @throws SftpConnectorException when the server cannot be reached or refuses the credentials
     */
    public SftpSession open() {
        if (closed) {
            throw new SftpConnectorException("SFTP server '" + name + "' is closed");
        }
        startClient();
        SftpConnectorException last = null;
        for (int attempt = 1; attempt <= CONNECT_ATTEMPTS; attempt++) {
            try {
                return connectOnce();
            } catch (SftpConnectorException e) {
                // a wrong host key or wrong credentials will not get better by trying again
                if (e instanceof SftpHostKeyException || e.getMessage().startsWith("Authentication to SFTP server")) {
                    throw e;
                }
                last = e;
                LOG.debug("Connection attempt {} to SFTP server '{}' failed: {}", attempt, name, e.getMessage());
                if (attempt < CONNECT_ATTEMPTS) {
                    try {
                        Thread.sleep(RETRY_PAUSE_MILLIS * attempt);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        e.addSuppressed(interrupted);
                        throw e;
                    }
                }
            }
        }
        throw last;
    }

    private SftpSession connectOnce() {
        String target = target();
        ClientSession session = null;
        try {
            session = client.connect(config.getUsername(), config.getHost(), config.getPort())
                    .verify(config.getConnectTimeout())
                    .getClientSession();
            if (config.getPassword() != null) {
                session.addPasswordIdentity(config.getPassword());
            }
            for (KeyPair keyPair : keyPairs) {
                session.addPublicKeyIdentity(keyPair);
            }
            session.auth().verify(config.getAuthTimeout());
            SftpClient sftp = SftpClientFactory.instance().createSftpClient(session);
            LOG.debug("Connected to SFTP server '{}' ({})", name, target);
            return new SftpSession(this, session, sftp);
        } catch (IOException | RuntimeException e) {
            closeQuietly(session, e);
            throw connectFailure(target, e);
        }
    }

    private SftpConnectorException connectFailure(String target, Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SftpHostKeyException hostKey) {
                return new SftpHostKeyException(hostKey.getMessage());
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        String message = e.getMessage();
        if (message != null && message.contains("No more authentication methods")) {
            return new SftpConnectorException(
                    "Authentication to SFTP server '" + name + "' (" + target + ") failed: the server rejected the "
                            + "configured credentials",
                    e);
        }
        return new SftpConnectorException(
                "Cannot connect to SFTP server '" + name + "' (" + target + "): " + message, e);
    }

    private String target() {
        return config.getUsername() + "@" + config.getHost() + ":" + config.getPort();
    }

    private synchronized void startClient() {
        if (!client.isStarted()) {
            client.start();
        }
    }

    private static void closeQuietly(ClientSession session, Throwable primary) {
        if (session == null) {
            return;
        }
        try {
            session.close();
        } catch (IOException | RuntimeException e) {
            primary.addSuppressed(e);
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        client.stop();
    }

    private static List<KeyPair> loadKeys(String serverName, SftpServerConfig config) {
        String key = config.getPrivateKey();
        if (key == null) {
            return List.of();
        }
        String where = "SFTP server '" + serverName + "': ";
        byte[] bytes;
        if (key.startsWith("-----BEGIN")) {
            bytes = key.getBytes(StandardCharsets.UTF_8);
        } else if (key.startsWith("file:")) {
            // explicitly a path: it may be named in the message
            String named = key.substring("file:".length());
            try {
                bytes = Files.readAllBytes(Path.of(named));
            } catch (IOException | InvalidPathException e) {
                throw new SftpConnectorException(
                        where + "cannot read the private-key file '" + named + "': " + e.getMessage(), e);
            }
        } else {
            // a path or key material in another format (PuTTY, a headerless key body): until it is
            // known to be an existing file, the value is never put into a message or a cause
            Path file = existingFile(key);
            if (file == null) {
                throw new SftpConnectorException(where
                        + "private-key is not a PEM key and no readable file (give the key as PEM text, a "
                        + "'-----BEGIN' block in OpenSSH or PKCS#8 format, or the path of a key file)");
            }
            try {
                bytes = Files.readAllBytes(file);
            } catch (IOException e) {
                throw new SftpConnectorException(
                        where + "cannot read the private-key file '" + file + "': " + e.getMessage(), e);
            }
        }
        try (InputStream in = new ByteArrayInputStream(bytes)) {
            Iterable<KeyPair> loaded = SecurityUtils.loadKeyPairIdentities(
                    null,
                    NamedResource.ofName("sftp-" + serverName),
                    in,
                    FilePasswordProvider.of(config.getPrivateKeyPassphrase()));
            List<KeyPair> pairs = new ArrayList<>();
            if (loaded != null) {
                loaded.forEach(pairs::add);
            }
            if (pairs.isEmpty()) {
                throw new SftpConnectorException(where + "private-key contains no usable private key");
            }
            return List.copyOf(pairs);
        } catch (IOException | GeneralSecurityException | IllegalArgumentException e) {
            // the cause is chained, not echoed: parser messages can quote key material
            throw new SftpConnectorException(
                    where + "cannot load the private key (wrong passphrase, unsupported format, or the optional "
                            + "Bouncy Castle libraries are missing for an encrypted key): "
                            + e.getClass().getSimpleName(),
                    e);
        }
    }

    /** The value as a readable regular file, or {@code null} when it names none. */
    private static Path existingFile(String value) {
        Path file;
        try {
            file = Path.of(value);
        } catch (InvalidPathException e) {
            // not a path; its message would quote the value, so it is not chained
            return null;
        }
        return Files.isRegularFile(file) && Files.isReadable(file) ? file : null;
    }

    /** Verifies the server's host key against the pinned fingerprint or the known_hosts file. */
    private static final class HostKeyVerifier implements ServerKeyVerifier {

        private final String serverName;
        private final SftpServerConfig config;
        private final ServerKeyVerifier knownHosts;

        HostKeyVerifier(String serverName, SftpServerConfig config) {
            this.serverName = serverName;
            this.config = config;
            this.knownHosts = config.getKnownHosts() == null
                    ? null
                    : new KnownHostsServerKeyVerifier(
                            config.isStrictHostKeyChecking()
                                    ? RejectAllServerKeyVerifier.INSTANCE
                                    : AcceptAllServerKeyVerifier.INSTANCE,
                            Path.of(config.getKnownHosts()));
        }

        @Override
        public boolean verifyServerKey(ClientSession session, SocketAddress remoteAddress, PublicKey serverKey) {
            String presented = KeyUtils.getFingerPrint(serverKey);
            if (config.getHostKeyFingerprint() != null) {
                Map.Entry<Boolean, String> check = KeyUtils.checkFingerPrint(config.getHostKeyFingerprint(), serverKey);
                if (check != null && check.getKey()) {
                    return true;
                }
                throw new SftpHostKeyException(
                        "Host key of SFTP server '" + serverName + "' (" + config.getHost() + ":"
                                + config.getPort() + ") does not match host-key-fingerprint: the server presented "
                                + presented
                                + " (" + KeyUtils.getKeyType(serverKey) + "), expected "
                                + config.getHostKeyFingerprint()
                                + ". Possible man-in-the-middle attack; the connection was closed before any credential was sent");
            }
            if (knownHosts != null) {
                if (knownHosts.verifyServerKey(session, remoteAddress, serverKey)) {
                    return true;
                }
                throw new SftpHostKeyException("Host key of SFTP server '" + serverName + "' (" + config.getHost() + ":"
                        + config.getPort() + ") is not trusted: the server presented " + presented + " ("
                        + KeyUtils.getKeyType(serverKey) + "), which differs from the entry in the known-hosts file '"
                        + config.getKnownHosts() + "' or has no entry there. The connection was closed before any "
                        + "credential was sent");
            }
            // strict-host-key-checking=false without a trust anchor: validated as 'tests only'
            LOG.warn(
                    "SFTP server '{}': host key verification is disabled, accepting key {}; configure known-hosts or "
                            + "host-key-fingerprint",
                    serverName,
                    presented);
            return true;
        }
    }
}

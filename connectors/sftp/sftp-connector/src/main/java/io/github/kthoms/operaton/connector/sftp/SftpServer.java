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
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.sshd.client.SshClient;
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
 * <p>The host key is verified before any credential is sent. The server never trusts the user's
 * {@code ~/.ssh}: only the configured {@code known-hosts} file, {@code host-key-fingerprint} and
 * {@code private-key} are used.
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
     * @param config the settings; validated here
     * @throws SftpConnectorException for invalid settings or an unreadable private key
     */
    public SftpServer(String name, SftpServerConfig config) {
        this.name = name;
        this.config = config;
        config.validate(name);
        this.keyPairs = loadKeys(name, config);
        this.client = SshClient.setUpDefaultClient();
        client.setServerKeyVerifier(new HostKeyVerifier(name, config));
        // never pick up identities from the user's ~/.ssh: only what is configured is used
        client.setKeyIdentityProvider(KeyIdentityProvider.EMPTY_KEYS_PROVIDER);
        CoreModuleProperties.IDLE_TIMEOUT.set(client, config.getOperationTimeout());
    }

    public String name() {
        return name;
    }

    public SftpServerConfig config() {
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
        } else {
            Path file = Path.of(key.startsWith("file:") ? key.substring("file:".length()) : key);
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
        } catch (IOException | GeneralSecurityException e) {
            // the cause is chained, not echoed: parser messages can quote key material
            throw new SftpConnectorException(
                    where + "cannot load the private key (wrong passphrase, unsupported format, or the optional "
                            + "Bouncy Castle libraries are missing for an encrypted key): "
                            + e.getClass().getSimpleName(),
                    e);
        }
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

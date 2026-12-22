/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PublicKey;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.channel.ChannelExec;
import org.apache.sshd.client.channel.ClientChannelEvent;
import org.apache.sshd.client.config.hosts.HostConfigEntryResolver;
import org.apache.sshd.client.config.keys.ClientIdentityLoader;
import org.apache.sshd.client.keyverifier.KnownHostsServerKeyVerifier;
import org.apache.sshd.client.keyverifier.RejectAllServerKeyVerifier;
import org.apache.sshd.client.keyverifier.ServerKeyVerifier;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.NamedResource;
import org.apache.sshd.common.config.keys.FilePasswordProvider;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.keyprovider.KeyIdentityProvider;
import org.apache.sshd.common.session.SessionContext;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.apache.sshd.core.CoreModuleProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One configured SSH server: validated settings, the parsed private key and a long-lived SSH client
 * that is shared by all calls. Every {@linkplain #execute(SshCommand) command} opens its own
 * connection and closes it when the command finished, so concurrent use from the job executor is
 * safe.
 *
 * <p>The host key is verified before any credential is sent. Nothing of the engine's OS user is
 * used: not {@code ~/.ssh/config} (no {@code HostName}, {@code Port}, {@code User}, {@code
 * IdentityFile} or {@code ProxyJump} from there), not the default identities {@code ~/.ssh/id_*}
 * and not an SSH agent; only the configured host, port, user, {@code known-hosts} file, {@code
 * host-key-fingerprint}, password and {@code private-key} are used. The client offers no CBC ciphers
 * and no SHA-1 host key or user key signatures ({@code ssh-rsa}, {@code ssh-dss}); RSA keys use
 * {@code rsa-sha2-256} and {@code rsa-sha2-512}. Neither the command line nor its input is logged.
 *
 * <p>The configuration is copied at construction, so later changes to the object passed in have
 * no effect; {@link #settings()} shows it without its secrets.
 *
 * <p>Thread-safe. Call {@link #close()} to stop the SSH client's threads.
 */
public final class SshServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SshServer.class);

    private static final int CONNECT_ATTEMPTS = 3;
    private static final long RETRY_PAUSE_MILLIS = 500;
    /** Room above the command timeout before the transport gives up on a silent connection. */
    private static final Duration TRANSPORT_GRACE = Duration.ofMinutes(1);
    /** The keepalive request an OpenSSH server answers with a failure reply, which counts as a reply. */
    private static final String HEARTBEAT_REQUEST = "keepalive@openssh.com";
    /** Characters of stderr quoted in a failure message. */
    private static final int STDERR_IN_MESSAGE = 1000;
    /** Signature algorithms that hash with SHA-1; MINA offers them by default, OpenSSH no longer does. */
    private static final Set<String> SHA1_SIGNATURES =
            Set.of("ssh-rsa", "ssh-rsa-cert-v01@openssh.com", "ssh-dss", "ssh-dss-cert-v01@openssh.com");

    private final String name;
    private final SshServerConfig config;
    private final int stringVariableLimit;
    private final int maxOutputBytes;
    private final List<KeyPair> keyPairs;
    private final SshClient client;
    private volatile boolean closed;

    /**
     * @param name the name of the server, used in messages
     * @param config the settings; validated here
     * @throws SshConnectorException for invalid settings, an unreadable private key, or when the SSH
     *     library offers no cipher or signature algorithm besides CBC and SHA-1 ones
     */
    public SshServer(String name, SshServerConfig config) {
        this(name, config, SshServerConfig.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param name the name of the server, used in messages
     * @param config the settings; validated here
     * @param stringVariableLimit the longest string variable of the engine's database, between 1 and
     *     4000 (2000 on Oracle); the delegate stores output up to this length as a string variable
     * @throws SshConnectorException for invalid settings, an unreadable private key, or when the SSH
     *     library offers no cipher or signature algorithm besides CBC and SHA-1 ones
     */
    public SshServer(String name, SshServerConfig config, int stringVariableLimit) {
        this.name = name;
        SshServerConfig.checkStringVariableLimit(stringVariableLimit);
        this.stringVariableLimit = stringVariableLimit;
        // a private copy: whoever holds the object passed in cannot change host, credentials or the
        // trust anchor after validation
        this.config = Objects.requireNonNull(config, "config").copy();
        this.config.validate(name);
        this.maxOutputBytes = this.config.getMaxOutputBytes() != null
                ? this.config.getMaxOutputBytes()
                : SshServerConfig.DEFAULT_MAX_OUTPUT_BYTES;
        this.keyPairs = loadKeys(name, this.config);
        this.client = SshClient.setUpDefaultClient();
        client.setServerKeyVerifier(new HostKeyVerifier(name, this.config));
        isolateFromTheUserEnvironment(client);
        restrictAlgorithms(client);
        // a command may be silent for its whole timeout: the transport must not close the session first
        Duration transport = this.config.getCommandTimeout().plus(TRANSPORT_GRACE);
        CoreModuleProperties.IDLE_TIMEOUT.set(client, transport);
        CoreModuleProperties.NIO2_READ_TIMEOUT.set(client, transport);
        configureHeartbeat(client, this.config);
    }

    /**
     * A silent network partition keeps the TCP connection open without any packet arriving, so only the transport
     * timeouts above (the command timeout plus a minute) would end it. A keepalive request that asks for a reply is
     * sent every {@code heartbeat-interval}; after {@code heartbeat-max-missed} unanswered ones MINA closes the
     * session, which fails the running command.
     */
    private static void configureHeartbeat(SshClient client, SshServerConfig config) {
        Duration interval = config.getHeartbeatInterval();
        if (interval.isZero()) {
            return;
        }
        CoreModuleProperties.HEARTBEAT_REQUEST.set(client, HEARTBEAT_REQUEST);
        CoreModuleProperties.HEARTBEAT_INTERVAL.set(client, interval);
        // a positive value makes the request ask for a reply and kills the session after that many without one
        CoreModuleProperties.HEARTBEAT_NO_REPLY_MAX.set(client, config.getHeartbeatMaxMissed());
    }

    /**
     * MINA's default client reads the engine OS user's {@code ~/.ssh/config} on every connect (its
     * {@code HostName}, {@code Port}, {@code User}, {@code IdentityFile} and {@code ProxyJump} would
     * override the configuration), loads {@code ~/.ssh/id_*} when no identity provider is set, and
     * asks an SSH agent when an agent factory is set. All of that is switched off: only the
     * configured values and credentials are used.
     */
    private static void isolateFromTheUserEnvironment(SshClient client) {
        client.setHostConfigEntryResolver(HostConfigEntryResolver.EMPTY);
        client.setKeyIdentityProvider(KeyIdentityProvider.EMPTY_KEYS_PROVIDER);
        client.setClientIdentityLoader(NoClientIdentities.INSTANCE);
        client.setAgentFactory(null);
    }

    /**
     * Removes CBC ciphers and SHA-1 signatures from what the client offers.
     *
     * @throws SshConnectorException when nothing else is left
     */
    static void restrictAlgorithms(SshClient client) {
        client.setCipherFactories(client.getCipherFactories().stream()
                .filter(cipher -> !cipher.getName().endsWith("-cbc"))
                .toList());
        client.setSignatureFactories(client.getSignatureFactories().stream()
                .filter(signature -> !SHA1_SIGNATURES.contains(signature.getName()))
                .toList());
        if (client.getCipherFactories().isEmpty()
                || client.getSignatureFactories().isEmpty()) {
            throw new SshConnectorException(
                    "The SSH library offers no cipher or signature algorithm besides CBC and SHA-1 ones; the SSH "
                            + "connector refuses those");
        }
    }

    public String name() {
        return name;
    }

    /** The settings of this server without its secrets (password, private key, passphrase). */
    public SshServerSettings settings() {
        return new SshServerSettings(
                config.getHost(),
                config.getPort(),
                config.getUsername(),
                config.getPassword() != null,
                config.getPrivateKey() != null,
                config.getKnownHosts(),
                config.getHostKeyFingerprint(),
                config.getConnectTimeout(),
                config.getAuthTimeout(),
                config.getCommandTimeout(),
                config.getHeartbeatInterval(),
                config.getHeartbeatMaxMissed(),
                maxOutputBytes,
                stringVariableLimit);
    }

    /**
     * Connects, verifies the host key, authenticates, runs the command and waits until it finished.
     * Establishing the connection is retried up to three times on a transport failure; the command
     * itself is never retried.
     *
     * @return the exit code and the output, whatever the exit code is
     * @throws SshHostKeyException when the host key is not trusted
     * @throws SshAuthenticationException when the server rejects the credentials
     * @throws SshCommandTimeoutException when the command runs longer than its timeout
     * @throws SshOutputTooLargeException when stdout or stderr exceeds the output cap
     * @throws SshCommandFailedException when the command ends without an exit code (killed by a signal)
     * @throws SshConnectorException for every other failure, for example an unreachable server
     */
    public SshCommandResult execute(SshCommand command) {
        Duration timeout = resolveTimeout(command.timeout());
        int cap = outputCap(command.maxOutputBytes());
        startClient();
        ClientSession session = connect();
        try {
            return run(session, command, timeout, cap);
        } finally {
            try {
                session.close();
            } catch (IOException | RuntimeException e) {
                // the command finished (or failed loudly already); a failing close is worth a note only
                LOG.warn("Closing the connection to SSH server '{}' failed: {}", name, e.toString());
            }
        }
    }

    private Duration resolveTimeout(Duration requested) {
        Duration limit = config.getCommandTimeout();
        if (requested == null) {
            return limit;
        }
        if (requested.isZero() || requested.isNegative()) {
            throw new SshConnectorException("timeout must be a positive duration, was " + requested);
        }
        if (requested.compareTo(limit) > 0) {
            throw new SshConnectorException("timeout " + requested + " exceeds the command-timeout " + limit
                    + " of SSH server '" + name + "'; a call can only shorten it");
        }
        return requested;
    }

    /** The longest string variable of the engine's database, as configured for the plugin. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The cap of stdout and of stderr, each, in bytes, for a call: the server's {@code
     * max-output-bytes}, or the lower value the call asks for.
     *
     * @param requested the call's {@code maxOutputBytes}, or {@code null}
     * @throws SshConnectorException when the call asks for less than 1 or for more than the server's cap
     */
    public int outputCap(Integer requested) {
        int limit = maxOutputBytes;
        if (requested == null) {
            return limit;
        }
        if (requested < 1) {
            throw new SshConnectorException("maxOutputBytes must be positive, was " + requested);
        }
        if (requested > limit) {
            throw new SshConnectorException("maxOutputBytes " + requested + " exceeds the max-output-bytes " + limit
                    + " of SSH server '" + name + "'; a call can only lower it");
        }
        return requested;
    }

    private ClientSession connect() {
        SshConnectorException last = null;
        for (int attempt = 1; attempt <= CONNECT_ATTEMPTS; attempt++) {
            if (closed) {
                // closed while this call waited for its next attempt
                SshConnectorException closedFailure = closedException();
                if (last != null) {
                    closedFailure.addSuppressed(last);
                }
                throw closedFailure;
            }
            try {
                return connectOnce();
            } catch (SshHostKeyException | SshAuthenticationException e) {
                // a wrong host key or wrong credentials will not get better by trying again
                throw e;
            } catch (SshConnectorException e) {
                if (closed) {
                    // the client was stopped under the call: another attempt cannot succeed
                    SshConnectorException closedFailure = closedException();
                    closedFailure.addSuppressed(e);
                    throw closedFailure;
                }
                last = e;
                LOG.debug("Connection attempt {} to SSH server '{}' failed: {}", attempt, name, e.getMessage());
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

    private ClientSession connectOnce() {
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
            LOG.debug("Connected to SSH server '{}' ({})", name, target);
            return session;
        } catch (IOException | RuntimeException e) {
            closeAfterFailure(session, e);
            throw connectFailure(target, e);
        }
    }

    private SshCommandResult run(ClientSession session, SshCommand command, Duration timeout, int cap) {
        long started = System.nanoTime();
        CappedOutput stdout = new CappedOutput(cap);
        CappedOutput stderr = new CappedOutput(cap);
        ChannelExec channel;
        try {
            channel = session.createExecChannel(command.commandLine());
        } catch (IOException e) {
            throw new SshConnectorException(
                    "Cannot open a command channel on SSH server '" + name + "' (" + target() + "): " + e.getMessage(),
                    e);
        }
        stdout.attach(channel);
        stderr.attach(channel);
        // an empty input still sends end-of-file, so a command that reads stdin does not wait forever
        channel.setIn(new ByteArrayInputStream(command.stdin()));
        channel.setOut(stdout);
        channel.setErr(stderr);
        try {
            channel.open().verify(timeout);
            Duration remaining = timeout.minusNanos(System.nanoTime() - started);
            Set<ClientChannelEvent> events = remaining.isNegative() || remaining.isZero()
                    ? EnumSet.of(ClientChannelEvent.TIMEOUT)
                    : channel.waitFor(EnumSet.of(ClientChannelEvent.CLOSED), remaining);
            Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
            if (stdout.exceeded() || stderr.exceeded()) {
                String stream = stdout.exceeded() ? "stdout" : "stderr";
                throw new SshOutputTooLargeException(
                        "The command on SSH server '" + name + "' wrote more than " + cap + " bytes to " + stream
                                + "; the channel was closed. Raise max-output-bytes of the server (and of the call), or make the "
                                + "command print less",
                        stream,
                        cap);
            }
            if (events.contains(ClientChannelEvent.TIMEOUT)) {
                throw new SshCommandTimeoutException(
                        "The command on SSH server '" + name + "' did not finish within " + timeout
                                + "; the channel and the connection were closed",
                        timeout);
            }
            Integer exitStatus = channel.getExitStatus();
            String err = stderr.text();
            if (exitStatus == null) {
                String signal = channel.getExitSignal();
                if (signal == null && !session.isOpen()) {
                    String lost = "The connection to SSH server '" + name + "' (" + target() + ") was lost before "
                            + "the command ended; the command may still be running on the server. ";
                    if (config.getHeartbeatInterval().isZero()) {
                        lost += "The server closed the connection (the heartbeat is off, heartbeat-interval is zero, "
                                + "so a silent network partition is not detected)";
                    } else {
                        lost += "The server closed the connection, or it did not answer "
                                + config.getHeartbeatMaxMissed() + " keepalive requests sent every "
                                + config.getHeartbeatInterval() + " (heartbeat-interval, heartbeat-max-missed)";
                    }
                    throw new SshCommandFailedException(lost, null);
                }
                throw new SshCommandFailedException(
                        "The command on SSH server '" + name + "' ended without an exit code"
                                + (signal != null ? " (terminated by signal " + signal + ")" : "")
                                + stderrTail(err),
                        null);
            }
            LOG.debug("Command on SSH server '{}' exited with {} after {} ms", name, exitStatus, elapsed.toMillis());
            return new SshCommandResult(exitStatus, stdout.text(), err, elapsed);
        } catch (IOException e) {
            throw new SshConnectorException(
                    "Running a command on SSH server '" + name + "' (" + target() + ") failed: " + e.getMessage(), e);
        } finally {
            channel.close(true);
        }
    }

    /** The last {@value #STDERR_IN_MESSAGE} characters of stderr for a failure message, or nothing. */
    public static String stderrTail(String stderr) {
        if (stderr == null || stderr.isBlank()) {
            return "";
        }
        String trimmed = stderr.strip();
        if (trimmed.length() > STDERR_IN_MESSAGE) {
            trimmed = "..." + trimmed.substring(trimmed.length() - STDERR_IN_MESSAGE);
        }
        return "; stderr: " + trimmed;
    }

    private SshConnectorException connectFailure(String target, Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SshHostKeyException hostKey) {
                return new SshHostKeyException(hostKey.getMessage());
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        String message = e.getMessage();
        if (message != null && message.contains("No more authentication methods")) {
            return new SshAuthenticationException(
                    "Authentication to SSH server '" + name + "' (" + target + ") failed: the server rejected the "
                            + "configured credentials",
                    e);
        }
        return new SshConnectorException("Cannot connect to SSH server '" + name + "' (" + target + "): " + message, e);
    }

    private String target() {
        return config.getUsername() + "@" + config.getHost() + ":" + config.getPort();
    }

    /** Checks and starts under the lock of {@link #close()}, so a closed client is never started again. */
    private synchronized void startClient() {
        if (closed) {
            throw closedException();
        }
        if (!client.isStarted()) {
            client.start();
        }
    }

    private SshConnectorException closedException() {
        return new SshConnectorException("SSH server '" + name + "' is closed");
    }

    private static void closeAfterFailure(ClientSession session, Throwable primary) {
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

    private static List<KeyPair> loadKeys(String serverName, SshServerConfig config) {
        String key = config.getPrivateKey();
        if (key == null) {
            return List.of();
        }
        String where = "SSH server '" + serverName + "': ";
        // a byte order mark in front of pasted PEM text is not part of the key
        String text = key.startsWith("\uFEFF") ? key.substring(1) : key;
        byte[] bytes;
        if (text.startsWith("-----BEGIN")) {
            bytes = text.getBytes(StandardCharsets.UTF_8);
        } else {
            bytes = readKeyFile(where, text.startsWith("file:") ? text.substring("file:".length()) : text);
        }
        try (InputStream in = new ByteArrayInputStream(bytes)) {
            Iterable<KeyPair> loaded = SecurityUtils.loadKeyPairIdentities(
                    null,
                    NamedResource.ofName("ssh-" + serverName),
                    in,
                    FilePasswordProvider.of(config.getPrivateKeyPassphrase()));
            List<KeyPair> pairs = new ArrayList<>();
            if (loaded != null) {
                loaded.forEach(pairs::add);
            }
            if (pairs.isEmpty()) {
                throw new SshConnectorException(where + "private-key contains no usable private key");
            }
            return List.copyOf(pairs);
        } catch (IOException | GeneralSecurityException | IllegalArgumentException e) {
            // neither echoed nor chained: parser messages can quote key material; a malformed body
            // (for example invalid base64) surfaces as an IllegalArgumentException
            throw new SshConnectorException(where
                    + "cannot load the private key (wrong passphrase or unsupported format): "
                    + e.getClass().getSimpleName());
        }
    }

    /**
     * Reads the key file. The value is never part of a message, nor is a cause whose message
     * repeats it: a key pasted without its PEM header ends up here and must not reach a log.
     */
    private static byte[] readKeyFile(String where, String location) {
        String problem;
        if (location.indexOf('\n') >= 0 || location.indexOf('\r') >= 0 || location.length() > 4096) {
            problem = "not a file path";
        } else {
            try {
                return Files.readAllBytes(Path.of(location));
            } catch (IOException | RuntimeException e) {
                problem = e.getClass().getSimpleName();
            }
        }
        throw new SshConnectorException(where
                + "private-key is neither PEM text (starting with -----BEGIN) nor the path of a readable key file ("
                + problem + "); the value is not shown because it may be key material");
    }

    /**
     * Collects one output stream of a command up to the cap. Past the cap it keeps nothing more,
     * remembers the overflow and closes the channel, so a chatty command is stopped instead of
     * filling the memory; {@link SshServer#run} then fails the call.
     */
    private static final class CappedOutput extends OutputStream {

        private final int cap;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private volatile ChannelExec channel;
        private volatile boolean exceeded;

        CappedOutput(int cap) {
            this.cap = cap;
        }

        void attach(ChannelExec channel) {
            this.channel = channel;
        }

        @Override
        public void write(int b) {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public synchronized void write(byte[] bytes, int offset, int length) {
            if (exceeded) {
                return;
            }
            if (buffer.size() + (long) length > cap) {
                exceeded = true;
                ChannelExec current = channel;
                if (current != null) {
                    current.close(true);
                }
                return;
            }
            buffer.write(bytes, offset, length);
        }

        boolean exceeded() {
            return exceeded;
        }

        synchronized String text() {
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }

    /**
     * Loads no identity: MINA asks its loader only for {@code IdentityFile}s of {@code ~/.ssh/config}
     * and for the default {@code ~/.ssh/id_*}, both switched off; a call would be a bug and fails.
     */
    private static final class NoClientIdentities implements ClientIdentityLoader {

        static final NoClientIdentities INSTANCE = new NoClientIdentities();

        @Override
        public boolean isValidLocation(NamedResource location) {
            throw new IllegalStateException(
                    "The SSH connector loads no identity from the user's files; only private-key is used");
        }

        @Override
        public Iterable<KeyPair> loadClientIdentities(
                SessionContext session, NamedResource location, FilePasswordProvider provider) {
            throw new IllegalStateException(
                    "The SSH connector loads no identity from the user's files; only private-key is used");
        }
    }

    /** Verifies the server's host key against the pinned fingerprint or the known_hosts file. */
    private static final class HostKeyVerifier implements ServerKeyVerifier {

        private final String serverName;
        private final SshServerConfig config;
        private final ServerKeyVerifier knownHosts;

        HostKeyVerifier(String serverName, SshServerConfig config) {
            this.serverName = serverName;
            this.config = config;
            this.knownHosts = config.getKnownHosts() == null
                    ? null
                    : new KnownHostsServerKeyVerifier(
                            RejectAllServerKeyVerifier.INSTANCE, Path.of(config.getKnownHosts()));
        }

        @Override
        public boolean verifyServerKey(ClientSession session, SocketAddress remoteAddress, PublicKey serverKey) {
            String presented = KeyUtils.getFingerPrint(serverKey);
            if (config.getHostKeyFingerprint() != null) {
                Map.Entry<Boolean, String> check = KeyUtils.checkFingerPrint(config.getHostKeyFingerprint(), serverKey);
                if (check != null && check.getKey()) {
                    return true;
                }
                throw new SshHostKeyException(
                        "Host key of SSH server '" + serverName + "' (" + config.getHost() + ":"
                                + config.getPort() + ") does not match host-key-fingerprint: the server presented "
                                + presented + " (" + KeyUtils.getKeyType(serverKey) + "), expected "
                                + config.getHostKeyFingerprint()
                                + ". Possible man-in-the-middle attack; the connection was closed before any credential was sent");
            }
            if (knownHosts.verifyServerKey(session, remoteAddress, serverKey)) {
                return true;
            }
            throw new SshHostKeyException("Host key of SSH server '" + serverName + "' (" + config.getHost() + ":"
                    + config.getPort() + ") is not trusted: the server presented " + presented + " ("
                    + KeyUtils.getKeyType(serverKey) + "), which differs from the entry in the known-hosts file '"
                    + config.getKnownHosts() + "' or has no entry there. The connection was closed before any "
                    + "credential was sent");
        }
    }
}

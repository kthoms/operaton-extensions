/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import com.hierynomus.mserref.NtStatus;
import com.hierynomus.mssmb2.SMBApiException;
import com.hierynomus.protocol.commons.socket.ProxySocketFactory;
import com.hierynomus.smbj.SMBClient;
import com.hierynomus.smbj.SmbConfig;
import com.hierynomus.smbj.auth.AuthenticationContext;
import com.hierynomus.smbj.auth.NtlmAuthenticator;
import com.hierynomus.smbj.connection.Connection;
import com.hierynomus.smbj.session.Session;
import com.hierynomus.smbj.share.DiskShare;
import com.hierynomus.smbj.share.Share;
import java.io.IOException;
import java.time.Clock;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One configured SMB server and share: validated settings and a long-lived SMB client that is shared by
 * all calls. A call {@linkplain #open() opens} its own authenticated session and share connection; the TCP
 * connection to the host underneath is shared and reference counted by the client, so one dropped connection
 * fails the calls that use it at that moment. Concurrent use from the job executor is safe; the session is
 * closed when the {@link SmbSession} is.
 *
 * <p>Only the configured host, port, share, domain, user and password are used. The connection
 * negotiates SMB 3.0 or newer by default, requires signed messages by default, authenticates with NTLM
 * only (no Kerberos configuration of the operating system, no guest or anonymous session), does not follow
 * DFS referrals to other servers and does not use the JVM's proxy settings.
 *
 * <p>The configuration is copied when the server is created, so a later change to the object that
 * was passed in has no effect; {@link #config()} returns a copy without the password.
 *
 * <p>Thread-safe. Call {@link #close()} to release the client.
 */
public final class SmbServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SmbServer.class);

    private static final int CONNECT_ATTEMPTS = 3;
    private static final long RETRY_PAUSE_MILLIS = 500;

    private final String name;
    private final SmbServerConfig config;
    private final SMBClient client;
    private final Clock clock;
    private volatile boolean closed;

    /**
     * @param name the name of the server, used in messages
     * @param config the settings; copied and validated here, later changes to it have no effect
     * @throws SmbConnectorException for invalid settings
     */
    public SmbServer(String name, SmbServerConfig config) {
        this(name, config, Clock.systemUTC());
    }

    /** As {@link #SmbServer(String, SmbServerConfig)} with the clock that measures the operation timeout. */
    SmbServer(String name, SmbServerConfig config, Clock clock) {
        this.clock = clock;
        this.name = name;
        this.config = Objects.requireNonNull(config, "config").copy();
        this.config.validate(name);
        SmbDialects.Minimum minimum = SmbDialects.parse(
                "SMB server '" + name + "': ", this.config.getMinDialect(), this.config.isAllowSmb2());
        long timeout = this.config.getOperationTimeout().toMillis();
        SmbConfig smbConfig = SmbConfig.builder()
                .withDialects(minimum.offered())
                .withSigningRequired(this.config.isSigningRequired())
                .withEncryptData(this.config.isEncryptData())
                .withDfsEnabled(false)
                .withMultiProtocolNegotiate(false)
                .withAuthenticators(new NtlmAuthenticator.Factory())
                .withSocketFactory(new ProxySocketFactory(
                        java.net.Proxy.NO_PROXY,
                        Math.toIntExact(this.config.getConnectTimeout().toMillis())))
                .withTimeout(timeout, TimeUnit.MILLISECONDS)
                .build();
        this.client = new SMBClient(smbConfig);
        if (!this.config.isSigningRequired()) {
            LOG.warn(
                    "SMB server '{}': signing-required is off, the connection is only signed when the server insists",
                    name);
        }
    }

    public String name() {
        return name;
    }

    /**
     * The settings of this server as a new copy without the {@code password}; changing the copy does not
     * change the server.
     */
    public SmbServerConfig config() {
        return config.copyWithoutSecrets();
    }

    /** The clock behind the operation timeout. */
    Clock clock() {
        return clock;
    }

    /** The validated settings the server uses, secrets included; never handed out of the package. */
    SmbServerConfig settings() {
        return config;
    }

    /**
     * Connects, negotiates, authenticates and connects to the share. A transport failure is retried up to
     * three times, with pauses of 0.5 and 1 second; {@code connect-timeout} applies to each attempt, so the worst case
     * before the operation starts is three timeouts plus the pauses. Rejected credentials, a missing share and a
     * failed negotiation are not retried.
     *
     * @throws SmbConnectorException when the server cannot be reached or refuses the credentials
     */
    public SmbSession open() {
        if (closed) {
            throw new SmbConnectorException("SMB server '" + name + "' is closed");
        }
        SmbConnectorException last = null;
        for (int attempt = 1; attempt <= CONNECT_ATTEMPTS; attempt++) {
            try {
                return connectOnce();
            } catch (SmbConnectorException e) {
                if (!e.retryable()) {
                    throw e;
                }
                last = e;
                LOG.debug("Connection attempt {} to SMB server '{}' failed: {}", attempt, name, e.getMessage());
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

    private SmbSession connectOnce() {
        String target = target();
        Connection connection = null;
        Session session = null;
        Share share = null;
        try {
            connection = client.connect(config.getHost(), config.getPort());
            AuthenticationContext authentication = new AuthenticationContext(
                    config.getUsername(),
                    config.getPassword().toCharArray(),
                    config.getDomain() == null ? "" : config.getDomain());
            session = connection.authenticate(authentication);
            if (session.isGuest() || session.isAnonymous()) {
                // a server that maps an unknown user or a wrong password to a guest (Samba "map to guest = bad
                // user") would otherwise give a session that the configured credentials did not earn
                throw new SmbConnectorException(
                        "Authentication to SMB server '" + name + "' (" + target + ") failed: the server gave a "
                                + (session.isGuest() ? "guest" : "anonymous")
                                + " session instead of authenticating user '"
                                + config.getUsername() + "'; guest and anonymous sessions are never accepted",
                        false);
            }
            if (config.isEncryptData() && !session.shouldEncryptData()) {
                throw new SmbConnectorException(
                        "SMB server '" + name + "' (" + target + ") does not support SMB 3 encryption, but "
                                + "encrypt-data is on; the connection was closed before any file operation",
                        false);
            }
            share = session.connectShare(config.getShare());
            if (!(share instanceof DiskShare disk)) {
                throw new SmbConnectorException(
                        "SMB server '" + name + "' (" + target + "): '" + config.getShare() + "' is not a file share",
                        false);
            }
            LOG.debug("Connected to SMB server '{}' ({})", name, target);
            return new SmbSession(this, connection, session, disk);
        } catch (SmbConnectorException e) {
            closeQuietly(share, session, connection, e);
            throw e;
        } catch (IOException | RuntimeException e) {
            closeQuietly(share, session, connection, e);
            throw connectFailure(target, e);
        }
    }

    private SmbConnectorException connectFailure(String target, Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            if (cause instanceof com.hierynomus.smbj.session.SMB2GuestSigningRequiredException) {
                return new SmbConnectorException(
                        "Authentication to SMB server '" + name + "' (" + target + ") failed: the server gave a guest "
                                + "session instead of authenticating user '" + config.getUsername()
                                + "'; guest and anonymous sessions are never accepted",
                        e,
                        false);
            }
            if (cause instanceof SMBApiException api) {
                NtStatus status = api.getStatus();
                if (status == NtStatus.STATUS_LOGON_FAILURE
                        || status == NtStatus.STATUS_ACCESS_DENIED
                        || status == NtStatus.STATUS_ACCOUNT_DISABLED
                        || status == NtStatus.STATUS_PASSWORD_EXPIRED) {
                    return new SmbConnectorException(
                            "Authentication to SMB server '" + name + "' (" + target + ") failed: the server rejected "
                                    + "the configured credentials (" + status + ")",
                            e,
                            false);
                }
                if (status == NtStatus.STATUS_BAD_NETWORK_NAME) {
                    return new SmbConnectorException(
                            "SMB server '" + name + "' (" + target + ") has no share named '" + config.getShare() + "'",
                            e,
                            false);
                }
                return new SmbConnectorException(
                        "Cannot connect to SMB server '" + name + "' (" + target + "): " + api.getMessage(), e, false);
            }
        }
        String message = e.getMessage();
        // a dialect, signing or encryption requirement the server cannot meet will not get better by trying again
        boolean negotiation = message != null
                && (message.contains("dialect") || message.contains("signing") || message.contains("ncrypt"));
        return new SmbConnectorException(
                "Cannot connect to SMB server '" + name + "' (" + target + "): "
                        + e.getClass().getSimpleName() + ": " + message,
                e,
                !negotiation);
    }

    private String target() {
        return config.getUsername() + "@" + config.getHost() + ":" + config.getPort() + "/" + config.getShare();
    }

    private static void closeQuietly(Share share, Session session, Connection connection, Throwable primary) {
        for (AutoCloseable resource : new AutoCloseable[] {share, session, connection}) {
            if (resource == null) {
                continue;
            }
            try {
                resource.close();
            } catch (Exception e) {
                primary.addSuppressed(e);
            }
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        client.close();
    }
}

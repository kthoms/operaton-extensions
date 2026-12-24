/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Objects;
import javax.net.ssl.SSLException;
import javax.net.ssl.X509TrustManager;
import org.apache.commons.net.MalformedServerReplyException;
import org.apache.commons.net.ftp.FTP;
import org.apache.commons.net.ftp.FTPClient;
import org.apache.commons.net.ftp.FTPReply;
import org.apache.commons.net.ftp.FTPSClient;
import org.apache.commons.net.util.TrustManagerUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One configured FTP or FTPS server: validated settings and the loaded trust store. A call {@linkplain
 * #open() opens} its own connection, so concurrent use from the job executor is safe; the connection is
 * closed when the {@link FtpSession} is.
 *
 * <p>With TLS the certificate chain and the host name are verified during the handshake, before the user
 * name or the password is sent; the explicit variant refuses to continue when the server does not accept
 * {@code AUTH TLS}, so it never falls back to clear text. The data connections are encrypted ({@code PROT P}).
 * The data connection of a passive transfer always goes to the host of the control connection: the address
 * in the server's {@code PASV} reply is ignored, so a server cannot make the engine connect somewhere else.
 * Every data connection resumes the TLS session of the control connection ({@link TlsSessionReuse}), which servers
 * such as vsftpd with {@code require_ssl_reuse=YES} demand.
 *
 * <p>The configuration is copied when the server is created, so a later change to the object that was passed
 * in has no effect; {@link #config()} returns a copy without the secrets.
 *
 * <p>Thread-safe.
 */
public final class FtpServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(FtpServer.class);

    private static final int CONNECT_ATTEMPTS = 3;
    private static final long RETRY_PAUSE_MILLIS = 500;

    /** A connection failure that trying again cannot fix: wrong credentials, an untrusted certificate. */
    private static final class Permanent extends FtpConnectorException {
        private static final long serialVersionUID = 1L;

        Permanent(String message) {
            super(message);
        }
    }

    private final String name;
    private final FtpServerConfig config;
    private final X509TrustManager trustManager;
    // the sockets of the control and plain data connections are made by it; replaced only by tests
    private volatile javax.net.SocketFactory socketFactory = javax.net.SocketFactory.getDefault();
    private volatile boolean closed;

    /**
     * @param name the name of the server, used in messages
     * @param config the settings; copied and validated here, later changes to it have no effect
     * @throws FtpConnectorException for invalid settings or an unreadable trust store
     */
    public FtpServer(String name, FtpServerConfig config) {
        this.name = name;
        this.config = Objects.requireNonNull(config, "config").copy();
        this.config.validate(name);
        if (this.config.getSecurity() == FtpServerConfig.Security.NONE) {
            LOG.warn(
                    "FTP server '{}': clear-text FTP (allow-plain-ftp): the password and the files travel unencrypted",
                    name);
        } else if (!this.config.isVerifyHostname()) {
            LOG.warn(
                    "FTP server '{}': verify-hostname is off: any certificate the trust store accepts is accepted for any host",
                    name);
        }
        this.trustManager =
                this.config.getSecurity() == FtpServerConfig.Security.NONE ? null : loadTrustManager(name, this.config);
    }

    public String name() {
        return name;
    }

    /**
     * The settings of this server as a new copy without the secrets ({@code password}, {@code
     * trustStorePassword}); changing the copy does not change the server.
     */
    public FtpServerConfig config() {
        return config.copyWithoutSecrets();
    }

    /** The validated settings the server uses, secrets included; never handed out of the package. */
    FtpServerConfig settings() {
        return config;
    }

    /**
     * Connects, secures the connection, logs in and switches to binary transfers. A transport failure is retried
     * up to three times; a rejected certificate or credential is not.
     *
     * @throws FtpTlsException when the TLS handshake fails or the server does not offer TLS
     * @throws FtpConnectorException when the server cannot be reached or refuses the credentials
     */
    public FtpSession open() {
        // one deadline for the whole call, retries included; the session cancels it when it closes
        CallDeadline deadline = new CallDeadline(config.getCallTimeout());
        try {
            return open(deadline, true);
        } catch (RuntimeException e) {
            deadline.cancel();
            throw e;
        }
    }

    /**
     * Like {@link #open()}, but the call is bounded by {@code deadline}, which the caller created (and cancels): a
     * unit of work with several sessions, such as one poll of the inbound poller, shares one. Nothing is retried
     * once it has passed.
     */
    public FtpSession open(CallDeadline deadline) {
        return open(Objects.requireNonNull(deadline, "deadline"), false);
    }

    /** Test seam: the factory that makes the raw sockets of control and plain data connections. */
    void useSocketFactory(javax.net.SocketFactory factory) {
        this.socketFactory = Objects.requireNonNull(factory, "factory");
    }

    private FtpConnectorException expiredWhileConnecting(CallDeadline deadline) {
        return new Permanent("Cannot connect to FTP server '" + name + "' (" + target()
                + "): the call exceeded the call-timeout of " + deadline.limit() + " and its connection was closed");
    }

    private FtpSession open(CallDeadline deadline, boolean ownsDeadline) {
        if (closed) {
            throw new FtpConnectorException("FTP server '" + name + "' is closed");
        }
        FtpConnectorException last = null;
        for (int attempt = 1; attempt <= CONNECT_ATTEMPTS; attempt++) {
            if (deadline.expired() || deadline.remaining().isZero()) {
                throw expiredWhileConnecting(deadline);
            }
            try {
                return connectOnce(deadline, ownsDeadline);
            } catch (FtpConnectorException e) {
                if (e instanceof FtpTlsException || e instanceof Permanent) {
                    throw e;
                }
                last = e;
                LOG.debug("Connection attempt {} to FTP server '{}' failed: {}", attempt, name, e.getMessage());
                if (attempt < CONNECT_ATTEMPTS) {
                    try {
                        // what is left of the call, no more
                        Thread.sleep(Math.min(
                                RETRY_PAUSE_MILLIS * attempt,
                                deadline.remaining().toMillis()));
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

    private FtpSession connectOnce(CallDeadline deadline, boolean ownsDeadline) {
        String target = target();
        FTPClient client;
        DataChannel channel;
        try {
            if (config.getSecurity() == FtpServerConfig.Security.NONE) {
                PlainFtpClient plain = new PlainFtpClient();
                client = plain;
                channel = plain;
            } else {
                TlsFtpClient tls = TlsFtpClient.create(
                        config.getSecurity() == FtpServerConfig.Security.IMPLICIT_TLS, trustManager, config.getHost());
                tls.setEndpointCheckingEnabled(config.isVerifyHostname());
                tls.setEnabledProtocols(config.tlsProtocolNames());
                client = tls;
                channel = tls;
            }
        } catch (GeneralSecurityException e) {
            throw new FtpConnectorException(
                    "Cannot create the TLS context for FTP server '" + name + "': "
                            + e.getClass().getSimpleName(),
                    e);
        }
        // every raw socket of this attempt is reported to the call deadline as soon as it exists
        channel.trackWith(deadline, socketFactory);
        try {
            configure(client);
            client.connect(config.getHost(), config.effectivePort());
            if (!FTPReply.isPositiveCompletion(client.getReplyCode())) {
                throw new FtpConnectorException("Cannot connect to FTP server '" + name + "' (" + target
                        + "): the server refused the connection with reply " + client.getReplyCode());
            }
            client.setSoTimeout(timeoutMillis(config.getOperationTimeout()));
            if (client instanceof FTPSClient tls) {
                tls.execPBSZ(0);
                tls.execPROT("P");
            }
            if (!client.login(config.getUsername(), config.getPassword())) {
                throw new Permanent("Authentication to FTP server '" + name + "' (" + target + ") failed: the server "
                        + "rejected the configured credentials (reply " + client.getReplyCode() + ")");
            }
            if (!client.setFileType(FTP.BINARY_FILE_TYPE)) {
                throw new FtpConnectorException("Cannot switch FTP server '" + name + "' (" + target
                        + ") to binary transfers (reply " + client.getReplyCode() + ")");
            }
            if (config.isPassiveMode()) {
                client.enterLocalPassiveMode();
            } else {
                client.enterLocalActiveMode();
            }
            LOG.debug("Connected to FTP server '{}' ({})", name, target);
            return new FtpSession(this, client, channel, deadline, ownsDeadline);
        } catch (IOException | RuntimeException e) {
            boolean expired = deadline.expired();
            disconnectQuietly(client, e);
            if (expired) {
                // not retried: the time of the call is used up
                throw expiredWhileConnecting(deadline);
            }
            throw connectFailure(target, client.getReplyCode(), e);
        }
    }

    private void configure(FTPClient client) {
        client.setControlEncoding(config.getControlEncoding());
        client.setConnectTimeout(timeoutMillis(config.getConnectTimeout()));
        client.setDefaultTimeout(timeoutMillis(config.getConnectTimeout()));
        client.setDataTimeout(config.getOperationTimeout());
        client.setRemoteVerificationEnabled(true);
        // the data connection goes to the host of the control connection, whatever the PASV reply says. Commons Net
        // does that by default, but the JVM property org.apache.commons.net.ftp.ipAddressFromPasvResponse=true of
        // the host application turns it off for every client, so it is set explicitly
        client.setIpAddressFromPasvResponse(false);
    }

    private RuntimeException connectFailure(String target, int replyCode, Throwable e) {
        if (e instanceof FtpConnectorException connector) {
            return connector;
        }
        // the text of the failure can be what the server wrote: only DEBUG sees it
        LOG.debug("Connecting to FTP server '{}' failed: {}", name, e.toString());
        if (isTlsFailure(e)) {
            return new FtpTlsException(
                    "TLS handshake with FTP server '" + name + "' (" + target + ") failed: " + tlsReason(e, replyCode)
                            + "; the connection was closed before the user name was sent",
                    causeOf(e));
        }
        return new FtpConnectorException(
                "Cannot connect to FTP server '" + name + "' (" + target + "): " + describe(e), causeOf(e));
    }

    private static boolean isTlsFailure(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            if (cause instanceof SSLException) {
                return true;
            }
        }
        return false;
    }

    private String tlsReason(Throwable e, int replyCode) {
        for (Throwable cause = e; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            if (cause instanceof java.security.cert.CertificateException) {
                return "the server certificate was not accepted ("
                        + cause.getClass().getSimpleName()
                        + "): it is not trusted by the "
                        + (config.getTrustStore() == null ? "JVM trust store" : "configured trust-store")
                        + ", has expired, or "
                        + (config.isVerifyHostname()
                                ? "is not valid for the host '" + config.getHost() + "'"
                                : "is invalid");
            }
        }
        if (e.getClass() == SSLException.class && e.getCause() == null && replyCode != 0) {
            // what Commons Net throws when the server refuses AUTH, PBSZ or PROT: its message is the server's reply
            return "the server refused one of the TLS setup commands (AUTH TLS, PBSZ 0 or PROT P; reply " + replyCode
                    + ")";
        }
        return "the server did not complete the TLS negotiation ("
                + e.getClass().getSimpleName()
                + "); it must support "
                + (config.getSecurity() == FtpServerConfig.Security.IMPLICIT_TLS
                        ? "implicit TLS on this port"
                        : "AUTH TLS");
    }

    /** A description of a failure that does not echo what the server wrote. */
    static String describe(Throwable e) {
        if (e instanceof MalformedServerReplyException) {
            return "the server sent a malformed reply";
        }
        if (e instanceof SocketTimeoutException) {
            return "timed out";
        }
        if (e instanceof BoundedControlReader.ControlLimitException) {
            return e.getMessage();
        }
        // the class only: the message of a library exception can echo what the server or the caller sent
        return e.getClass().getSimpleName();
    }

    /**
     * The cause to chain to a connector exception: never the library exception itself, because the message of a
     * Commons Net exception can be the text the server wrote (a refused {@code AUTH}, the reply to {@code SYST}),
     * and the cause chain is stored with the failed job. The returned cause has the class name of the original as its
     * message and the original's stack trace, and so on down the chain; the original is logged at DEBUG by the caller.
     * Nothing for a malformed reply.
     */
    static Throwable causeOf(Throwable e) {
        return causeOf(e, 10);
    }

    private static Throwable causeOf(Throwable e, int depth) {
        if (e == null
                || depth == 0
                || e instanceof MalformedServerReplyException
                || e instanceof BoundedControlReader.ControlLimitException) {
            return null;
        }
        return new SanitizedCause(e, depth);
    }

    /** A failure as it is stored: where it happened and what kind it was, without its message. */
    private static final class SanitizedCause extends IOException {
        private static final long serialVersionUID = 1L;

        SanitizedCause(Throwable original, int depth) {
            super(
                    original.getClass().getName(),
                    original.getCause() == original ? null : causeOf(original.getCause(), depth - 1));
            setStackTrace(original.getStackTrace());
        }
    }

    private String target() {
        return config.getUsername() + "@" + config.getHost() + ":" + config.effectivePort();
    }

    private static int timeoutMillis(java.time.Duration duration) {
        return (int) Math.min(duration.toMillis(), Integer.MAX_VALUE);
    }

    private static void disconnectQuietly(FTPClient client, Throwable primary) {
        try {
            if (client.isConnected()) {
                client.disconnect();
            }
        } catch (IOException | RuntimeException e) {
            primary.addSuppressed(e);
        }
    }

    @Override
    public void close() {
        closed = true;
    }

    /**
     * The trust manager that checks the server certificate chain against the configured trust store, or the
     * JVM's. Commons Net's own default only checks that the certificate has not expired, so one is always set.
     */
    private static X509TrustManager loadTrustManager(String serverName, FtpServerConfig config) {
        String where = "FTP server '" + serverName + "': ";
        try {
            KeyStore store = null;
            if (config.getTrustStore() != null) {
                store = KeyStore.getInstance(config.getTrustStoreType());
                char[] password = config.getTrustStorePassword() == null
                        ? null
                        : config.getTrustStorePassword().toCharArray();
                try (InputStream in = Files.newInputStream(Path.of(config.getTrustStore()))) {
                    store.load(in, password);
                }
            }
            return TrustManagerUtils.getDefaultTrustManager(store);
        } catch (IOException | GeneralSecurityException e) {
            // the cause is chained, not echoed: a wrong password or a corrupt file is the likely reason
            throw new FtpConnectorException(
                    where + "cannot load the trust-store (wrong password, or not a " + config.getTrustStoreType()
                            + " file): " + e.getClass().getSimpleName(),
                    e);
        }
    }
}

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
        if (closed) {
            throw new FtpConnectorException("FTP server '" + name + "' is closed");
        }
        FtpConnectorException last = null;
        for (int attempt = 1; attempt <= CONNECT_ATTEMPTS; attempt++) {
            try {
                return connectOnce();
            } catch (FtpConnectorException e) {
                if (e instanceof FtpTlsException || e instanceof Permanent) {
                    throw e;
                }
                last = e;
                LOG.debug("Connection attempt {} to FTP server '{}' failed: {}", attempt, name, e.getMessage());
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

    private FtpSession connectOnce() {
        String target = target();
        FTPClient client = newClient();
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
            if (!(client instanceof DataChannel channel)) {
                throw new IllegalStateException("The FTP client of server '" + name + "' cannot open data connections");
            }
            return new FtpSession(this, client, channel);
        } catch (IOException | RuntimeException e) {
            disconnectQuietly(client, e);
            throw connectFailure(target, e);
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

    private RuntimeException connectFailure(String target, Throwable e) {
        if (e instanceof FtpConnectorException connector) {
            return connector;
        }
        if (isTlsFailure(e)) {
            return new FtpTlsException(
                    "TLS handshake with FTP server '" + name + "' (" + target + ") failed: " + tlsReason(e)
                            + "; the connection was closed before the user name was sent",
                    e);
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

    private String tlsReason(Throwable e) {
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
        // the class only: the message of a library exception can echo what the server or the caller sent
        return e.getClass().getSimpleName();
    }

    /** The cause worth chaining: nothing for a malformed reply, whose text is the server's. */
    static Throwable causeOf(Throwable e) {
        return e instanceof MalformedServerReplyException ? null : e;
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

    private FTPClient newClient() {
        if (config.getSecurity() == FtpServerConfig.Security.NONE) {
            return new PlainFtpClient();
        }
        TlsFtpClient client = new TlsFtpClient(config.getSecurity() == FtpServerConfig.Security.IMPLICIT_TLS);
        client.setTrustManager(trustManager);
        client.setEndpointCheckingEnabled(config.isVerifyHostname());
        client.setEnabledProtocols(new String[] {"TLSv1.3", "TLSv1.2"});
        return client;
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

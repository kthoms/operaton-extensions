/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.function.IntSupplier;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLContextSpi;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSessionContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;

/**
 * Makes the TLS handshake of a data connection resume the TLS session of the control connection.
 *
 * <p>Servers such as vsftpd (its default {@code require_ssl_reuse=YES}) and some ProFTPD and Pure-FTPd setups refuse a
 * data connection whose TLS session is not the one of the control connection. Commons Net 3.13 has no switch for it,
 * and the JDK finds a session to resume by the peer's host and port, which is the data port for a data connection.
 * Commons Net asks the {@link SSLContext} of the client for an unconnected socket for every data connection and
 * connects it itself; the context built here hands out a {@link ResumingSslSocket}, which layers TLS over the
 * connected socket under the host name and port of the control connection, so the JDK looks up, and resumes, the
 * session that the control connection established. A server that does not offer resumption simply gets a full
 * handshake. This is public JDK API (no reflection, no {@code --add-opens}).
 */
final class TlsSessionReuse {

    private TlsSessionReuse() {}

    /**
     * A TLS context that verifies certificates with {@code trustManager} and resumes the control connection's session
     * on data connections.
     *
     * @param controlHost the host name the client connected to
     * @param controlPort the port of the control connection of the client that uses the context
     */
    static SSLContext context(TrustManager trustManager, String controlHost, IntSupplier controlPort)
            throws GeneralSecurityException {
        SSLContext delegate = SSLContext.getInstance("TLS");
        delegate.init(null, new TrustManager[] {trustManager}, new SecureRandom());
        return new Context(delegate, controlHost, controlPort);
    }

    private static final class Context extends SSLContext {
        Context(SSLContext delegate, String controlHost, IntSupplier controlPort) {
            super(new Spi(delegate, controlHost, controlPort), delegate.getProvider(), delegate.getProtocol());
        }
    }

    private static final class Spi extends SSLContextSpi {
        private final SSLContext delegate;
        private final String controlHost;
        private final IntSupplier controlPort;
        private final SSLSocketFactory factory;

        Spi(SSLContext delegate, String controlHost, IntSupplier controlPort) {
            this.delegate = delegate;
            this.controlHost = controlHost;
            this.controlPort = controlPort;
            this.factory = new Factory(delegate.getSocketFactory(), controlHost, controlPort);
        }

        @Override
        protected void engineInit(KeyManager[] keyManagers, TrustManager[] trustManagers, SecureRandom random) {
            throw new IllegalStateException("The TLS context of an FTP connection is initialised already");
        }

        @Override
        protected SSLSocketFactory engineGetSocketFactory() {
            // one factory per context: it remembers the host name of the control connection
            return factory;
        }

        @Override
        protected SSLServerSocketFactory engineGetServerSocketFactory() {
            return delegate.getServerSocketFactory();
        }

        @Override
        protected SSLEngine engineCreateSSLEngine() {
            return delegate.createSSLEngine();
        }

        @Override
        protected SSLEngine engineCreateSSLEngine(String host, int port) {
            return delegate.createSSLEngine(host, port);
        }

        @Override
        protected SSLSessionContext engineGetServerSessionContext() {
            return delegate.getServerSessionContext();
        }

        @Override
        protected SSLSessionContext engineGetClientSessionContext() {
            return delegate.getClientSessionContext();
        }

        @Override
        protected SSLParameters engineGetDefaultSSLParameters() {
            return delegate.getDefaultSSLParameters();
        }

        @Override
        protected SSLParameters engineGetSupportedSSLParameters() {
            return delegate.getSupportedSSLParameters();
        }
    }

    /**
     * The socket factory of the context. Commons Net asks it for an unconnected socket for every data connection; that
     * socket is a {@link ResumingSslSocket}.
     */
    private static final class Factory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;
        private final String controlHost;
        private final IntSupplier controlPort;
        private volatile String lastHost;

        Factory(SSLSocketFactory delegate, String controlHost, IntSupplier controlPort) {
            this.delegate = delegate;
            this.controlHost = controlHost;
            this.controlPort = controlPort;
        }

        @Override
        public Socket createSocket() {
            return new ResumingSslSocket(delegate, () -> lastHost != null ? lastHost : controlHost, controlPort);
        }

        @Override
        public Socket createSocket(Socket socket, String host, int port, boolean autoClose) throws IOException {
            // Commons Net layers TLS over the control connection under a host name of its own choosing; the data
            // connections must use the very same one
            lastHost = host;
            return delegate.createSocket(socket, host, port, autoClose);
        }

        @Override
        public String[] getDefaultCipherSuites() {
            return delegate.getDefaultCipherSuites();
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return delegate.getSupportedCipherSuites();
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            return delegate.createSocket(host, port);
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localAddress, int localPort) throws IOException {
            return delegate.createSocket(host, port, localAddress, localPort);
        }

        @Override
        public Socket createSocket(InetAddress host, int port) throws IOException {
            return delegate.createSocket(host, port);
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort)
                throws IOException {
            return delegate.createSocket(address, port, localAddress, localPort);
        }
    }
}

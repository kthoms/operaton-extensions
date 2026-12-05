/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;

/** Builds the {@link SSLContext} of an account from its trust store, CA certificate and key store. Not API. */
final class Tls {

    private Tls() {}

    /** The context, or {@code null} when the account uses the JVM defaults. Fails at startup on unreadable stores. */
    static SSLContext context(String account, GoogleAccountConfig config) {
        if (config.getTrustStore() == null && config.getCaCertificate() == null && config.getKeyStore() == null) {
            return null;
        }
        String where = "Google account '" + account + "': ";
        try {
            TrustManager[] trustManagers = null;
            if (config.getTrustStore() != null || config.getCaCertificate() != null) {
                KeyStore trust = config.getTrustStore() != null
                        ? load(config.getTrustStore(), config.getTrustStorePassword(), config.getTrustStoreType())
                        : pem(config.getCaCertificate());
                TrustManagerFactory factory =
                        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                factory.init(trust);
                trustManagers = factory.getTrustManagers();
            }
            KeyManager[] keyManagers = null;
            if (config.getKeyStore() != null) {
                char[] password = password(config.getKeyStorePassword());
                KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                factory.init(
                        load(config.getKeyStore(), config.getKeyStorePassword(), config.getKeyStoreType()), password);
                keyManagers = factory.getKeyManagers();
            }
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(keyManagers, trustManagers, null);
            return context;
        } catch (IOException | GeneralSecurityException e) {
            throw new GoogleWorkspaceException(
                    where + "cannot set up TLS from the configured trust store, CA certificate or key store: "
                            + e.getClass().getSimpleName(),
                    e);
        }
    }

    private static KeyStore load(String path, String password, String type)
            throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance(type);
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            store.load(in, password == null ? null : password.toCharArray());
        }
        return store;
    }

    private static KeyStore pem(String path) throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            int index = 0;
            for (Certificate certificate :
                    CertificateFactory.getInstance("X.509").generateCertificates(in)) {
                store.setCertificateEntry("ca-" + index++, certificate);
            }
            if (index == 0) {
                throw new GeneralSecurityException("no certificate in the CA file");
            }
        }
        return store;
    }

    private static char[] password(String password) {
        return password == null ? new char[0] : password.toCharArray();
    }
}

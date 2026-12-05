/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.internal;

import io.github.kthoms.operaton.connector.vectorstore.TlsConfig;
import io.github.kthoms.operaton.connector.vectorstore.VectorStoreException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.Collection;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;

/** Builds the {@link SSLContext} of a {@link TlsConfig}. Stateless. */
public final class Tls {

    private Tls() {}

    /**
     * The context for the settings: the configured trust store or CA certificate (else the JVM default
     * trust store) and the configured client key store (else none).
     *
     * @param owner names the model for error messages
     */
    public static SSLContext sslContext(TlsConfig tls, String owner) {
        try {
            TrustManager[] trust = null;
            if (notBlank(tls.getTrustStore())) {
                trust = trustManagers(
                        load(tls.getTrustStore(), tls.getTrustStorePassword(), owner + "tls.trust-store"));
            } else if (notBlank(tls.getCaCertificate())) {
                trust = trustManagers(pemTrustStore(tls.getCaCertificate(), owner));
            }
            KeyManager[] keys = null;
            if (notBlank(tls.getKeyStore())) {
                KeyStore keyStore = load(tls.getKeyStore(), tls.getKeyStorePassword(), owner + "tls.key-store");
                KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                factory.init(keyStore, tls.getKeyStorePassword().toCharArray());
                keys = factory.getKeyManagers();
            }
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(keys, trust, null);
            return context;
        } catch (GeneralSecurityException e) {
            throw new VectorStoreException(owner + "tls: cannot set up TLS from the configured files", e);
        }
    }

    private static KeyStore load(String path, String password, String property) {
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            String type = path.toLowerCase(java.util.Locale.ROOT).endsWith(".jks") ? "JKS" : "PKCS12";
            KeyStore store = KeyStore.getInstance(type);
            store.load(in, password == null ? null : password.toCharArray());
            return store;
        } catch (IOException | GeneralSecurityException e) {
            throw new VectorStoreException(
                    property + ": cannot read the store '" + path + "' (wrong path or password?)", e);
        }
    }

    private static KeyStore pemTrustStore(String path, String owner) {
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            Collection<? extends Certificate> certificates =
                    CertificateFactory.getInstance("X.509").generateCertificates(in);
            if (certificates.isEmpty()) {
                throw new VectorStoreException(owner + "tls.ca-certificate: '" + path + "' holds no certificate");
            }
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(null, null);
            int index = 0;
            for (Certificate certificate : certificates) {
                store.setCertificateEntry("ca-" + index++, certificate);
            }
            return store;
        } catch (IOException | GeneralSecurityException e) {
            throw new VectorStoreException(owner + "tls.ca-certificate: cannot read the PEM file '" + path + "'", e);
        }
    }

    private static TrustManager[] trustManagers(KeyStore store) throws GeneralSecurityException {
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(store);
        return factory.getTrustManagers();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}

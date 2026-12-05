/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcExternalTasksSettings;
import io.grpc.ServerCredentials;
import io.grpc.TlsServerCredentials;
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
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;

/** Loads key stores, trust stores and PEM CA files into the key and trust managers gRPC takes. */
public final class TlsMaterial {

    private TlsMaterial() {}

    public static ServerCredentials serverCredentials(GrpcExternalTasksSettings.Tls tls) {
        TlsServerCredentials.Builder builder = TlsServerCredentials.newBuilder()
                .keyManager(keyManagers("tls.keyStore", tls.keyStore(), tls.keyStorePassword(), tls.storeType()));
        switch (tls.clientAuth()) {
            case NONE -> {}
            case OPTIONAL, REQUIRE -> {
                builder.trustManager(trustManagers(
                        "tls", tls.trustStore(), tls.trustStorePassword(), tls.storeType(), tls.caCertificate()));
                builder.clientAuth(
                        tls.clientAuth() == GrpcExternalTasksSettings.ClientAuth.REQUIRE
                                ? TlsServerCredentials.ClientAuth.REQUIRE
                                : TlsServerCredentials.ClientAuth.OPTIONAL);
            }
        }
        return builder.build();
    }

    /** The key managers of a key store file; fails with the property name and the path. */
    public static KeyManager[] keyManagers(String property, String path, String password, String storeType) {
        try {
            KeyStore store = load(property, path, password, storeType);
            KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            factory.init(store, chars(password));
            return factory.getKeyManagers();
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException(property + " '" + path + "' holds no usable private key", e);
        }
    }

    /**
     * The trust managers of a trust store file or a PEM file of CA certificates; with neither, the JVM's
     * default trust.
     */
    public static TrustManager[] trustManagers(
            String property, String trustStore, String trustStorePassword, String storeType, String caCertificate) {
        try {
            KeyStore store;
            if (trustStore != null) {
                store = load(property + ".trustStore", trustStore, trustStorePassword, storeType);
            } else if (caCertificate != null) {
                store = pem(property + ".caCertificate", caCertificate);
            } else {
                store = null;
            }
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(store);
            return factory.getTrustManagers();
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException(property + ": the trust material is not usable", e);
        }
    }

    private static KeyStore load(String property, String path, String password, String storeType) {
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            KeyStore store = KeyStore.getInstance(storeType);
            store.load(in, chars(password));
            return store;
        } catch (IOException | GeneralSecurityException e) {
            throw new IllegalArgumentException(
                    property + " '" + path + "' cannot be read as a " + storeType + " store (path, password and type?)",
                    e);
        }
    }

    private static KeyStore pem(String property, String path) {
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            Collection<? extends Certificate> certificates =
                    CertificateFactory.getInstance("X.509").generateCertificates(in);
            if (certificates.isEmpty()) {
                throw new IllegalArgumentException(property + " '" + path + "' contains no certificate");
            }
            KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
            store.load(null, null);
            int i = 0;
            for (Certificate certificate : certificates) {
                store.setCertificateEntry("ca-" + i++, certificate);
            }
            return store;
        } catch (IOException | GeneralSecurityException e) {
            throw new IllegalArgumentException(property + " '" + path + "' cannot be read as PEM certificates", e);
        }
    }

    private static char[] chars(String password) {
        return password == null ? new char[0] : password.toCharArray();
    }
}

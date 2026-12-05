/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.internal;

import io.github.kthoms.operaton.connector.gcppubsub.GcpConnectionConfig;
import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubException;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContext;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.TrustManagerFactory;

/** Builds the TLS context of a connection from its trust store and key store; never logs store contents. */
public final class Tls {

    private Tls() {}

    /**
     * @return the context, or {@code null} when the configuration names neither a trust store nor a key store
     * @throws GcpPubSubException when a store cannot be read
     */
    public static SslContext context(String connection, GcpConnectionConfig config) {
        if (config.getTrustStore() == null && config.getKeyStore() == null) {
            return null;
        }
        String where = "Google Cloud connection '" + connection + "': ";
        try {
            var builder = GrpcSslContexts.forClient();
            if (config.getTrustStore() != null) {
                KeyStore trust =
                        load(config.getTrustStore(), config.getTrustStoreType(), config.getTrustStorePassword());
                TrustManagerFactory factory =
                        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                factory.init(trust);
                builder.trustManager(factory);
            }
            if (config.getKeyStore() != null) {
                KeyStore keys = load(config.getKeyStore(), config.getKeyStoreType(), config.getKeyStorePassword());
                KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                factory.init(keys, password(config.getKeyStorePassword()));
                builder.keyManager(factory);
            }
            return builder.build();
        } catch (IOException | GeneralSecurityException e) {
            throw new GcpPubSubException(
                    where + "cannot set up TLS from the configured trust-store/key-store: "
                            + e.getClass().getSimpleName(),
                    e);
        }
    }

    private static KeyStore load(String path, String type, String password)
            throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance(type);
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            store.load(in, password(password));
        }
        return store;
    }

    private static char[] password(String password) {
        return password == null ? null : password.toCharArray();
    }
}

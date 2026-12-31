/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.internal;

import io.github.kthoms.operaton.connector.solr.SolrConnectionProperties;
import io.github.kthoms.operaton.connector.solr.SolrConnectorException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;

/**
 * Builds the {@link SSLContext} for the TLS settings of a connection: an optional trust store (else the JVM's default
 * trust) and an optional key store for mutual TLS. Certificate and host name verification always stay on. Stateless.
 */
final class TlsContexts {

    private TlsContexts() {}

    static SSLContext create(String name, SolrConnectionProperties p) {
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            KeyManager[] keyManagers = null;
            if (notBlank(p.getKeyStore())) {
                KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                char[] password = chars(p.getKeyStorePassword());
                factory.init(load(p.getKeyStore(), p.getKeyStoreType(), password), password);
                keyManagers = factory.getKeyManagers();
            }
            TrustManager[] trustManagers = null;
            if (notBlank(p.getTrustStore())) {
                TrustManagerFactory factory =
                        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                factory.init(load(p.getTrustStore(), p.getTrustStoreType(), chars(p.getTrustStorePassword())));
                trustManagers = factory.getTrustManagers();
            }
            context.init(keyManagers, trustManagers, null);
            return context;
        } catch (GeneralSecurityException | IOException e) {
            // the message of a store failure names the file and the problem, never a password
            throw new SolrConnectorException("Connection '" + name + "': cannot set up TLS: " + e.getMessage(), e);
        }
    }

    private static KeyStore load(String path, String type, char[] password)
            throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(notBlank(type) ? type : "PKCS12");
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            store.load(in, password);
        }
        return store;
    }

    private static char[] chars(String value) {
        return value == null ? null : value.toCharArray();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}

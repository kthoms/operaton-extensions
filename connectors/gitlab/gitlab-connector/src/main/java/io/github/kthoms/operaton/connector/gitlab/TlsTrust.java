/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/**
 * Builds the TLS context of an account that trusts a configured trust store instead of the JVM's, for a
 * self-managed GitLab whose certificate is signed by a private CA. Hostname verification stays on. Stateless.
 */
final class TlsTrust {

    private TlsTrust() {}

    /**
     * @param where names the account in failure messages
     * @return the context that trusts exactly the certificates of the store, or {@code null} when the account has
     *     no trust store (the JVM's default applies)
     * @throws GitlabException when the store is missing, unreadable, of another type or the password is wrong; the
     *     message names the property, never the password
     */
    static SSLContext sslContext(String where, GitlabAccountConfig config) {
        String file = config.getTrustStore();
        if (file == null || file.isBlank()) {
            if (config.getTrustStorePassword() != null
                    && !config.getTrustStorePassword().isEmpty()) {
                throw new GitlabException(where + ": trust-store-password is set but trust-store is not");
            }
            return null;
        }
        Path path = Path.of(file.trim());
        if (!Files.isReadable(path) || Files.isDirectory(path)) {
            throw new GitlabException(where + ": trust-store '" + path + "' is not a readable file");
        }
        String type =
                config.getTrustStoreType() == null || config.getTrustStoreType().isBlank()
                        ? "PKCS12"
                        : config.getTrustStoreType().trim();
        char[] password = config.getTrustStorePassword() == null
                ? new char[0]
                : config.getTrustStorePassword().toCharArray();
        try (InputStream in = Files.newInputStream(path)) {
            KeyStore store = KeyStore.getInstance(type);
            store.load(in, password);
            if (store.size() == 0) {
                throw new GitlabException(where + ": trust-store '" + path + "' contains no certificate");
            }
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(store);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, factory.getTrustManagers(), null);
            return context;
        } catch (IOException e) {
            throw new GitlabException(
                    where + ": trust-store '" + path + "' cannot be read as a " + type
                            + " store (wrong trust-store-type or trust-store-password?): "
                            + e.getClass().getSimpleName(),
                    e);
        } catch (GeneralSecurityException e) {
            throw new GitlabException(
                    where + ": trust-store '" + path + "' cannot be used as a " + type + " store: "
                            + e.getClass().getSimpleName(),
                    e);
        }
    }
}

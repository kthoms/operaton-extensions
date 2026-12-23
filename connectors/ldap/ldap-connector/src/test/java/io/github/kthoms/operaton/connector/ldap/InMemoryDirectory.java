/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import com.unboundid.ldap.listener.InMemoryListenerConfig;
import com.unboundid.ldap.sdk.LDAPException;
import com.unboundid.ldif.LDIFReader;
import com.unboundid.util.ssl.SSLUtil;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/** An in-memory directory (UnboundID) with the seed of {@code ldap/seed.ldif}, listening on a free port. */
final class InMemoryDirectory implements AutoCloseable {

    static final String BASE = "dc=example,dc=org";
    static final String ADMIN_DN = "cn=admin," + BASE;
    static final String ADMIN_PASSWORD = "admin-secret";

    private final InMemoryDirectoryServer server;

    /** Plain LDAP listener. */
    InMemoryDirectory() {
        this(null);
    }

    /** LDAP listener with StartTLS and an LDAPS listener, both using the certificate that {@code tls} holds. */
    InMemoryDirectory(SSLUtil tls) {
        try {
            InMemoryDirectoryServerConfig config = new InMemoryDirectoryServerConfig(BASE);
            config.addAdditionalBindCredentials(ADMIN_DN, ADMIN_PASSWORD);
            if (tls == null) {
                config.setListenerConfigs(InMemoryListenerConfig.createLDAPConfig("ldap", 0));
            } else {
                config.setListenerConfigs(
                        InMemoryListenerConfig.createLDAPConfig("ldap", null, 0, tls.createSSLSocketFactory()),
                        InMemoryListenerConfig.createLDAPSConfig(
                                "ldaps", null, 0, tls.createSSLServerSocketFactory(), tls.createSSLSocketFactory()));
            }
            server = new InMemoryDirectoryServer(config);
            server.startListening();
            reset();
        } catch (LDAPException | GeneralSecurityException e) {
            throw new IllegalStateException("Cannot start the in-memory directory", e);
        }
    }

    /** Restores the seed. */
    void reset() {
        try (InputStream root = resource("/ldap/root.ldif");
                InputStream seed = resource("/ldap/seed.ldif")) {
            byte[] ldif = (new String(root.readAllBytes(), StandardCharsets.UTF_8)
                            + new String(seed.readAllBytes(), StandardCharsets.UTF_8))
                    .getBytes(StandardCharsets.UTF_8);
            server.importFromLDIF(true, new LDIFReader(new ByteArrayInputStream(ldif)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (LDAPException e) {
            throw new IllegalStateException("Cannot load the seed", e);
        }
    }

    private static InputStream resource(String name) {
        InputStream stream = InMemoryDirectory.class.getResourceAsStream(name);
        if (stream == null) {
            throw new IllegalStateException(name + " is missing from the test classpath");
        }
        return stream;
    }

    int port() {
        return server.getListenPort("ldap");
    }

    int tlsPort() {
        return server.getListenPort("ldaps");
    }

    InMemoryDirectoryServer server() {
        return server;
    }

    /** Connection settings for the admin account over plain LDAP. */
    LdapConnectionProperties properties() {
        LdapConnectionProperties p = new LdapConnectionProperties();
        p.setUrl("ldap://localhost:" + port());
        p.setBindDn(ADMIN_DN);
        p.setBindPassword(ADMIN_PASSWORD);
        p.setBaseDn(BASE);
        return p;
    }

    @Override
    public void close() {
        server.shutDown(true);
    }
}

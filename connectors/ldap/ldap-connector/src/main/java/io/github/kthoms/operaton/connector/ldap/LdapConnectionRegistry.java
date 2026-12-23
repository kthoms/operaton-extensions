/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import com.unboundid.ldap.sdk.BindRequest;
import com.unboundid.ldap.sdk.LDAPConnectionOptions;
import com.unboundid.ldap.sdk.LDAPConnectionPool;
import com.unboundid.ldap.sdk.LDAPException;
import com.unboundid.ldap.sdk.PostConnectProcessor;
import com.unboundid.ldap.sdk.SimpleBindRequest;
import com.unboundid.ldap.sdk.SingleServerSet;
import com.unboundid.ldap.sdk.StartTLSPostConnectProcessor;
import com.unboundid.util.ssl.HostNameSSLSocketVerifier;
import com.unboundid.util.ssl.SSLUtil;
import com.unboundid.util.ssl.TrustStoreTrustManager;
import java.net.URI;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.SocketFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The named directory connections the connector can use: one {@link LDAPConnectionPool} per entry, bound as the
 * entry's service account.
 *
 * <p>Thread-safe: after construction the registry is read-only and the pools are thread-safe. {@link #close()} closes
 * the pools.
 */
public final class LdapConnectionRegistry implements AutoCloseable {

    /** Name used when a call does not select a connection. */
    public static final String DEFAULT_NAME = "default";

    private static final Logger LOG = LoggerFactory.getLogger(LdapConnectionRegistry.class);

    private record Entry(String name, LDAPConnectionPool pool, LdapConnectionProperties settings) {}

    private final Map<String, Entry> entries;
    private final AtomicBoolean closed = new AtomicBoolean();

    /**
     * @param properties settings by connection name
     * @throws LdapConnectorException if a connection is misconfigured or (with {@code verifyOnStartup}) cannot connect
     */
    public LdapConnectionRegistry(Map<String, LdapConnectionProperties> properties) {
        Map<String, Entry> built = new LinkedHashMap<>();
        List<LDAPConnectionPool> created = new ArrayList<>();
        try {
            for (Map.Entry<String, LdapConnectionProperties> e : properties.entrySet()) {
                String name = e.getKey();
                // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
                LdapConnectionProperties settings = e.getValue().copy();
                settings.validate(name);
                LDAPConnectionPool pool = createPool(name, settings);
                created.add(pool);
                built.put(name, new Entry(name, pool, settings));
            }
        } catch (RuntimeException ex) {
            created.forEach(LDAPConnectionPool::close);
            throw ex;
        }
        this.entries = Collections.unmodifiableMap(built);
        LOG.info("LDAP connector connections: {}", entries.keySet());
    }

    private static LDAPConnectionPool createPool(String name, LdapConnectionProperties s) {
        URI uri = s.uri(name);
        boolean ldaps = s.isLdaps(uri);
        LDAPConnectionOptions options = new LDAPConnectionOptions();
        options.setConnectTimeoutMillis((int) s.getConnectTimeout().toMillis());
        options.setResponseTimeoutMillis(s.getResponseTimeout().toMillis());
        options.setFollowReferrals(false);

        if (LdapConnectionProperties.isSet(s.getBindDn()) && !ldaps && !s.isStartTls()) {
            LOG.warn(
                    "LDAP connection '{}' binds as '{}' over plain ldap://: the bind password travels unencrypted;"
                            + " use ldaps:// or start-tls",
                    name,
                    s.getBindDn());
        }
        SocketFactory socketFactory = SocketFactory.getDefault();
        PostConnectProcessor postConnect = null;
        try {
            if (ldaps || s.isStartTls()) {
                SSLUtil ssl = LdapConnectionProperties.isSet(s.getTrustStore())
                        ? new SSLUtil(new TrustStoreTrustManager(
                                s.getTrustStore(),
                                s.getTrustStorePassword().toCharArray(),
                                s.getTrustStoreType(),
                                true))
                        : new SSLUtil();
                if (s.isVerifyHostname()) {
                    options.setSSLSocketVerifier(new HostNameSSLSocketVerifier(true));
                }
                if (ldaps) {
                    socketFactory = ssl.createSSLSocketFactory();
                } else {
                    postConnect = new StartTLSPostConnectProcessor(ssl.createSSLContext());
                }
            }
            BindRequest bind = LdapConnectionProperties.isSet(s.getBindDn())
                    ? new SimpleBindRequest(s.getBindDn(), s.getBindPassword())
                    : null;
            SingleServerSet serverSet = new SingleServerSet(uri.getHost(), s.port(uri), socketFactory, options);
            LDAPConnectionPool pool = new LDAPConnectionPool(
                    serverSet, bind, s.isVerifyOnStartup() ? 1 : 0, s.getMaxConnections(), postConnect);
            // The pool may resend a failed read (search, read, bind check) once when it finds the connection
            // invalid: reads are idempotent. Writes do not go through this path (see LdapOperations#write): a
            // write that the server applied before the connection dropped would be repeated and reported as
            // entryAlreadyExists/noSuchObject.
            pool.setRetryFailedOperationsDueToInvalidConnections(true);
            return pool;
        } catch (LDAPException e) {
            throw new LdapConnectorException(
                    "Connection '" + name + "': cannot connect to " + s.getUrl() + " (set verify-on-startup=false to"
                            + " connect on first use): " + e.getResultCode().getName() + ": " + e.getMessage(),
                    e);
        } catch (GeneralSecurityException e) {
            throw new LdapConnectorException(
                    "Connection '" + name + "': cannot set up TLS (trust-store " + s.getTrustStore() + "): "
                            + e.getMessage(),
                    e);
        }
    }

    public Set<String> names() {
        return entries.keySet();
    }

    /** The settings of a connection. A copy: changing it does not change the registry. */
    public LdapConnectionProperties settings(String name) {
        return entry(name).settings().copy();
    }

    /** The pool of a connection. */
    LDAPConnectionPool pool(String name) {
        if (closed.get()) {
            throw new LdapConnectorException("The LDAP connection registry is closed");
        }
        return entry(name).pool();
    }

    private Entry entry(String name) {
        Entry entry = entries.get(name);
        if (entry == null) {
            throw new LdapConnectorException(
                    "Unknown LDAP connection '" + name + "'; configured connections: " + entries.keySet());
        }
        return entry;
    }

    /** Closes the pools. Idempotent. */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            entries.values().forEach(e -> e.pool().close());
        }
    }
}

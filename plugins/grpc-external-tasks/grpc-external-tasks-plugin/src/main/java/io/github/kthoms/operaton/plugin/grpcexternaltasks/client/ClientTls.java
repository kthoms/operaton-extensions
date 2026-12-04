/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.client;

/**
 * TLS of the client. Trust comes from {@code caCertificate} (a PEM file) or {@code trustStore}; with neither the
 * JVM's default trust is used. A {@code keyStore} holds the client certificate for mutual TLS.
 *
 * @param caCertificate PEM file with the CA certificate(s) that sign the server certificate
 * @param trustStore trust store file; alternative to {@code caCertificate}
 * @param trustStorePassword its password
 * @param keyStore key store file with the client certificate and its private key
 * @param keyStorePassword its password
 * @param storeType type of both stores, {@code PKCS12} by default
 */
public record ClientTls(
        String caCertificate,
        String trustStore,
        String trustStorePassword,
        String keyStore,
        String keyStorePassword,
        String storeType) {

    public ClientTls {
        if (caCertificate != null && trustStore != null) {
            throw new IllegalArgumentException("tls: set either caCertificate or trustStore, not both");
        }
        storeType = storeType == null || storeType.isBlank() ? "PKCS12" : storeType;
    }

    /** TLS with the JVM's default trust. */
    public static ClientTls jvmTrust() {
        return new ClientTls(null, null, null, null, null, null);
    }

    /** TLS trusting the CA certificate(s) of a PEM file. */
    public static ClientTls caCertificate(String pemFile) {
        return new ClientTls(pemFile, null, null, null, null, null);
    }

    /** The same TLS with a client certificate for mutual TLS. */
    public ClientTls withClientCertificate(String keyStore, String keyStorePassword) {
        return new ClientTls(caCertificate, trustStore, trustStorePassword, keyStore, keyStorePassword, storeType);
    }

    @Override
    public String toString() {
        return "ClientTls[caCertificate=%s, trustStore=%s, keyStore=%s]".formatted(caCertificate, trustStore, keyStore);
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

/**
 * TLS settings of the HTTPS connection to an embedding endpoint. Without a trust store or CA
 * certificate the JVM's default trust store is used; the server certificate and its host name are
 * always verified. A JavaBean, so it can be configured from XML or Spring Boot properties.
 */
public class TlsConfig {

    private String trustStore;
    private String trustStorePassword;
    private String caCertificate;
    private String keyStore;
    private String keyStorePassword;

    public TlsConfig() {}

    /** Copy constructor. */
    public TlsConfig(TlsConfig other) {
        this.trustStore = other.trustStore;
        this.trustStorePassword = other.trustStorePassword;
        this.caCertificate = other.caCertificate;
        this.keyStore = other.keyStore;
        this.keyStorePassword = other.keyStorePassword;
    }

    /** Whether any TLS setting is present. */
    public boolean isConfigured() {
        return notBlank(trustStore) || notBlank(caCertificate) || notBlank(keyStore);
    }

    /** Checks the values and fails with a message naming the owner and the property. */
    public void validate(String owner) {
        if (notBlank(trustStore) && notBlank(caCertificate)) {
            throw new VectorStoreException(owner + "tls: set either trust-store or ca-certificate, not both");
        }
        if (notBlank(keyStore) && keyStorePassword == null) {
            throw new VectorStoreException(owner + "tls.key-store-password is required with tls.key-store");
        }
        if (notBlank(trustStore) && trustStorePassword == null) {
            throw new VectorStoreException(owner + "tls.trust-store-password is required with tls.trust-store");
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    public String getTrustStore() {
        return trustStore;
    }

    /** Path of a PKCS12 or JKS trust store with the CA certificates to trust (instead of the JVM default). */
    public void setTrustStore(String trustStore) {
        this.trustStore = trustStore;
    }

    public String getTrustStorePassword() {
        return trustStorePassword;
    }

    /** Password of the trust store. Never logged. */
    public void setTrustStorePassword(String trustStorePassword) {
        this.trustStorePassword = trustStorePassword;
    }

    public String getCaCertificate() {
        return caCertificate;
    }

    /** Path of a PEM file with the CA certificate(s) to trust (alternative to a trust store). */
    public void setCaCertificate(String caCertificate) {
        this.caCertificate = caCertificate;
    }

    public String getKeyStore() {
        return keyStore;
    }

    /** Path of a PKCS12 or JKS key store with the client certificate and key (mutual TLS). */
    public void setKeyStore(String keyStore) {
        this.keyStore = keyStore;
    }

    public String getKeyStorePassword() {
        return keyStorePassword;
    }

    /** Password of the key store and its key. Never logged. */
    public void setKeyStorePassword(String keyStorePassword) {
        this.keyStorePassword = keyStorePassword;
    }

    @Override
    public String toString() {
        return "TlsConfig[trustStore=" + trustStore + ", trustStorePassword=" + mask(trustStorePassword)
                + ", caCertificate=" + caCertificate + ", keyStore=" + keyStore + ", keyStorePassword="
                + mask(keyStorePassword) + "]";
    }

    private static String mask(String secret) {
        return secret == null || secret.isEmpty() ? "<none>" : "****";
    }
}

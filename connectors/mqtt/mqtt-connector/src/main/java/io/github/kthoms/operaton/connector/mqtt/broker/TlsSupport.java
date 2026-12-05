/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.mqtt.broker;

import com.hivemq.client.mqtt.MqttClientSslConfig;
import com.hivemq.client.mqtt.MqttClientSslConfigBuilder;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.Collection;
import java.util.Locale;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.TrustManagerFactory;

/**
 * Builds the client's TLS configuration from {@link BrokerConfig.Tls}. The client library verifies the host name of the
 * server certificate whenever no host name verifier is configured, which is never done here. Fails with an
 * {@link IllegalStateException} that names the file (never a password) when a store cannot be read.
 */
final class TlsSupport {

    private TlsSupport() {}

    static MqttClientSslConfig sslConfig(BrokerConfig config) {
        BrokerConfig.Tls tls = config.tls();
        MqttClientSslConfigBuilder builder = MqttClientSslConfig.builder();
        try {
            if (tls.caCertificate() != null) {
                builder.trustManagerFactory(trustFromPem(tls.caCertificate()));
            } else if (tls.trustStore() != null) {
                builder.trustManagerFactory(trustFromStore(tls));
            }
            if (tls.keyStore() != null) {
                builder.keyManagerFactory(keysFromStore(tls));
            }
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException(
                    "MQTT broker %s: cannot set up TLS (%s): %s"
                            .formatted(config.describe(), tls, e.getClass().getSimpleName() + ": " + e.getMessage()),
                    e);
        }
        return builder.build();
    }

    private static TrustManagerFactory trustFromPem(String pemFile) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        try (InputStream in = Files.newInputStream(Path.of(pemFile))) {
            Collection<? extends Certificate> certificates =
                    CertificateFactory.getInstance("X.509").generateCertificates(in);
            if (certificates.isEmpty()) {
                throw new GeneralSecurityException("'%s' holds no PEM certificate".formatted(pemFile));
            }
            int i = 0;
            for (Certificate certificate : certificates) {
                store.setCertificateEntry("ca-" + i++, certificate);
            }
        }
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(store);
        return factory;
    }

    private static TrustManagerFactory trustFromStore(BrokerConfig.Tls tls)
            throws GeneralSecurityException, IOException {
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(load(tls.trustStore(), tls.trustStorePassword(), tls.storeType()));
        return factory;
    }

    private static KeyManagerFactory keysFromStore(BrokerConfig.Tls tls) throws GeneralSecurityException, IOException {
        KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        char[] password = tls.keyStorePassword() == null
                ? new char[0]
                : tls.keyStorePassword().toCharArray();
        factory.init(load(tls.keyStore(), tls.keyStorePassword(), tls.storeType()), password);
        return factory;
    }

    private static KeyStore load(String file, String password, String type)
            throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(type.toUpperCase(Locale.ROOT));
        try (InputStream in = Files.newInputStream(Path.of(file))) {
            store.load(in, password == null ? null : password.toCharArray());
        }
        return store;
    }
}

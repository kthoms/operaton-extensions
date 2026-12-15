/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.example;

import io.github.kthoms.operaton.connector.gcs.GcsStoreConfig;
import io.github.kthoms.operaton.connector.gcs.spring.GcsConnectorProperties;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Demo only (applied after the properties are bound): signed URLs need a service account key, and the emulator has no service accounts. This gives the
 * {@code documents} store a throwaway key generated in memory at every start (nothing is stored or committed),
 * unless the store configures its own {@code signing-credentials-file} or {@code signing-credentials-json}. The
 * emulator does not check signatures; against Google Cloud Storage the credentials of a service account sign.
 */
@Configuration(proxyBeanMethods = false)
public class DemoSigningKey {

    @Bean
    static BeanPostProcessor demoSigningKeyForTheDocumentsStore() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof GcsConnectorProperties properties) {
                    GcsStoreConfig documents = properties.getStores().get("documents");
                    if (documents != null
                            && documents.getSigningCredentialsFile() == null
                            && documents.getSigningCredentialsJson() == null) {
                        documents.setSigningCredentialsJson(throwawayKeyJson());
                    }
                }
                return bean;
            }
        };
    }

    static String throwawayKeyJson() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            String pem = "-----BEGIN PRIVATE KEY-----\n"
                    + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                            .encodeToString(
                                    generator.generateKeyPair().getPrivate().getEncoded())
                    + "\n-----END PRIVATE KEY-----\n";
            return "{\"type\":\"service_account\",\"project_id\":\"example\",\"private_key_id\":\"demo\","
                    + "\"private_key\":\"" + pem.replace("\n", "\\n")
                    + "\",\"client_email\":\"demo-signer@example.iam.gserviceaccount.com\","
                    + "\"client_id\":\"1\"}";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("RSA is not available", e);
        }
    }
}

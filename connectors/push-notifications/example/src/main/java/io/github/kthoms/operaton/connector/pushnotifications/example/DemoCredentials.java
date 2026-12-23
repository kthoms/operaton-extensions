/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.example;

import io.github.kthoms.operaton.connector.pushnotifications.PushProviderConfig;
import io.github.kthoms.operaton.connector.pushnotifications.PushRegistry;
import io.github.kthoms.operaton.connector.pushnotifications.spring.PushNotificationsProperties;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Lets the example run offline: WireMock plays FCM and does not check the key, so when a test endpoint is configured
 * ({@code FCM_TEST_BASE_URL}) and no service account is ({@code FCM_SERVICE_ACCOUNT_JSON}), a throwaway one is
 * generated at startup and never stored. Without a test endpoint nothing is generated: the missing service account
 * stops the startup. A real deployment sets the variable, leaves {@code test-base-url} empty and needs none of this
 * class.
 */
@Configuration(proxyBeanMethods = false)
public class DemoCredentials {

    private static final Logger LOG = LoggerFactory.getLogger(DemoCredentials.class);

    @Bean
    public PushRegistry pushRegistry(PushNotificationsProperties properties) {
        properties.getProviders().forEach((name, config) -> {
            if (PushProviderConfig.FCM.equals(config.getProvider())
                    && config.getTestBaseUrl() != null
                    && (config.getServiceAccountJson() == null
                            || config.getServiceAccountJson().isBlank())) {
                LOG.warn(
                        "No service account configured for push provider '{}': generating a throwaway demo key; it"
                                + " works against the WireMock stand-in only",
                        name);
                config.setServiceAccountJson(demoServiceAccount());
            }
        });
        return new PushRegistry(properties.getProviders(), properties.getDefaultConfig());
    }

    private static String demoServiceAccount() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            String key = Base64.getEncoder()
                    .encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
            String pem = "-----BEGIN PRIVATE KEY-----\\n" + key + "\\n-----END PRIVATE KEY-----";
            return "{\"type\":\"service_account\",\"project_id\":\"demo-project\","
                    + "\"client_email\":\"demo@demo-project.iam.gserviceaccount.com\",\"private_key\":\"" + pem
                    + "\"}";
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot generate the demo key", e);
        }
    }
}

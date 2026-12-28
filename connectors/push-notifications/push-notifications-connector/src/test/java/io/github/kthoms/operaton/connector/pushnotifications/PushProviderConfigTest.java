/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.pushnotifications.internal.Json;
import org.junit.jupiter.api.Test;

/** What a provider configuration reports as secret. */
class PushProviderConfigTest {

    @Test
    void theBarePrivateKeyOfTheServiceAccountIsASecretNextToTheWholeFile() {
        PushProviderConfig config = TestSupport.fcm(null);
        String pem = TestSupport.pem(TestSupport.RSA.getPrivate());
        String escaped = Json.write(pem);
        escaped = escaped.substring(1, escaped.length() - 1);

        assertThat(config.secrets())
                .contains(config.getServiceAccountJson(), pem, escaped)
                .allSatisfy(secret -> assertThat(secret).isNotBlank());
    }

    @Test
    void aKeyFileThatIsNotJsonStillHidesItsWholeContent() {
        PushProviderConfig config = new PushProviderConfig();
        config.setServiceAccountJson("not json {super-secret-material");

        assertThat(config.secrets()).containsExactly("not json {super-secret-material");
    }

    @Test
    void theApnsKeyIsASecret() {
        PushProviderConfig config = TestSupport.apns(null);

        assertThat(config.secrets()).containsExactly(config.getPrivateKey());
    }

    @Test
    void theApnsKeyIsAlsoASecretAsTheProviderReadsItWithLiteralBackslashNLineBreaks() {
        PushProviderConfig config = TestSupport.apns(null);
        String pem = config.getPrivateKey();
        String oneLine = pem.strip().replace("\n", "\\n");
        config.setPrivateKey(oneLine);

        assertThat(oneLine).doesNotContain("\n");
        assertThat(config.secrets()).contains(oneLine, oneLine.replace("\\n", "\n"));
        // an error text that quotes the key after the line breaks were restored is cleaned as well
        assertThat(config.secrets()).anySatisfy(secret -> assertThat(secret).contains("\n-----END PRIVATE KEY-----"));
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Secrets (signatures, bearer tokens, private keys) appear neither in messages nor anywhere in the cause chain. */
class GcsSecretsTest {

    private static String trace(Throwable t) {
        StringWriter out = new StringWriter();
        t.printStackTrace(new PrintWriter(out));
        return out.toString();
    }

    @Test
    void failureRedactsSignaturesInTheMessageAndInEveryCause() {
        IllegalStateException inner =
                new IllegalStateException("inner GET http://h/b/o?X-Goog-Expires=1&X-Goog-Signature=INNERSECRET&x=1");
        RuntimeException outer =
                new RuntimeException("GET http://h/b/o?X-Goog-Signature=OUTERSECRET&X-Goog-Date=1", inner);

        GcsConnectorException e = GcsStore.failure("download from", "b", "o", outer);

        assertThat(trace(e)).doesNotContain("INNERSECRET", "OUTERSECRET");
        assertThat(trace(e)).contains("X-Goog-Signature=REDACTED").contains("java.lang.IllegalStateException");
        assertThat(e.getCause().getStackTrace()).isEqualTo(outer.getStackTrace());
    }

    @Test
    void redactsSignaturesBearerTokensAccessTokensAndPrivateKeys() {
        assertThat(GcsStore.redact("x?X-Goog-Signature=abcdef0123&X-Goog-Date=1"))
                .isEqualTo("x?X-Goog-Signature=REDACTED&X-Goog-Date=1");
        assertThat(GcsStore.redact("Authorization: Bearer ya29.SECRETTOKEN rest"))
                .doesNotContain("SECRETTOKEN")
                .contains("Bearer REDACTED");
        assertThat(GcsStore.redact("{\"access_token\":\"ya29.SECRETTOKEN\",\"expires_in\":3600}"))
                .doesNotContain("SECRETTOKEN");
        assertThat(GcsStore.redact("key -----BEGIN PRIVATE KEY-----\nMIIEvQSECRET\n-----END PRIVATE KEY-----\n tail"))
                .doesNotContain("MIIEvQSECRET")
                .contains("tail");
        assertThat(GcsStore.redact("a truncated key -----BEGIN PRIVATE KEY-----\nMIIEvQSECRET"))
                .doesNotContain("MIIEvQSECRET");
        assertThat(GcsStore.redact(null)).isNull();
    }

    @Test
    void malformedKeyContentNeverEchoesTheKey() {
        GcsStoreConfig garbage = new GcsStoreConfig();
        garbage.setCredentialsJson(
                "{\"type\":\"service_account\",\"private_key\":\"-----BEGIN PRIVATE KEY-----\\nTOPSECRETKEY\\n-----END PRIVATE KEY-----\\n\"}");
        try (GcsStoreRegistry registry = new GcsStoreRegistry(Map.of("garbage", garbage), null)) {
            assertThatThrownBy(() -> registry.store(null))
                    .isInstanceOf(GcsConnectorException.class)
                    .hasMessageContaining("Google Cloud Storage store 'garbage': cannot load the credentials")
                    .satisfies(e -> assertThat(trace(e)).doesNotContain("TOPSECRETKEY"));
        }
    }

    @Test
    void contentDispositionRefusesControlCharactersAndEncodesOddNames() {
        assertThat(GcsStore.contentDisposition("c", "k", "report.pdf"))
                .isEqualTo("attachment; filename=\"report.pdf\"");
        assertThat(GcsStore.contentDisposition("c", "k", "a\"b\\c.txt"))
                .startsWith("attachment; filename=\"abc.txt\"; filename*=UTF-8''a%22b%5Cc.txt");
        assertThat(GcsStore.contentDisposition("c", "k", "Bär ü.pdf"))
                .isEqualTo("attachment; filename=\"B_r _.pdf\"; filename*=UTF-8''B%C3%A4r%20%C3%BC.pdf");
        for (String bad : new String[] {"a\r\nSet-Cookie: x", "tab\there", "nul\u0000", "del\u007f"}) {
            assertThatThrownBy(() -> GcsStore.contentDisposition("c", "k", bad))
                    .isInstanceOf(GcsConnectorException.class)
                    .hasMessageContaining("control characters");
        }
    }
}

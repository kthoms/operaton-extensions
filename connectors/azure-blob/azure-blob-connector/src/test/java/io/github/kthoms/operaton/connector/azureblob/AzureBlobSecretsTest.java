/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.azure.storage.blob.sas.BlobContainerSasPermission;
import com.azure.storage.blob.sas.BlobServiceSasSignatureValues;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Secrets (SAS signatures, account keys) appear neither in messages nor anywhere in the cause chain. */
class AzureBlobSecretsTest {

    private static String trace(Throwable t) {
        StringWriter out = new StringWriter();
        t.printStackTrace(new PrintWriter(out));
        return out.toString();
    }

    @Test
    void failureRedactsSignaturesInTheMessageAndInEveryCause() {
        IllegalStateException inner = new IllegalStateException("inner GET http://h/c/b?se=1&sig=INNERSECRET%3D&sp=r");
        RuntimeException outer = new RuntimeException("GET http://h/c/b?sv=1&sig=OUTERSECRET%3D&sp=r", inner);

        AzureBlobConnectorException e = AzureBlobStore.failure("download from", "c", "b", outer);

        assertThat(trace(e)).doesNotContain("INNERSECRET", "OUTERSECRET");
        assertThat(trace(e)).contains("sig=REDACTED").contains("java.lang.IllegalStateException");
        assertThat(e.getCause().getStackTrace()).isEqualTo(outer.getStackTrace());
    }

    @Test
    void redactsEncodedSignaturesAccountKeysAndSasTokens() {
        assertThat(AzureBlobStore.redact("x?sig%3Dabc%2Fdef&se=1")).isEqualTo("x?sig%3DREDACTED&se=1");
        assertThat(AzureBlobStore.redact("AccountName=a;AccountKey=k3y==;BlobEndpoint=http://h"))
                .isEqualTo("AccountName=a;AccountKey=REDACTED;BlobEndpoint=http://h");
        assertThat(AzureBlobStore.redact("SharedAccessSignature=sv=1&sig=zz")).doesNotContain("zz");
        assertThat(AzureBlobStore.redact(null)).isNull();
    }

    @Test
    void aMalformedConnectionStringNeverEchoesTheAccountKey() {
        AzureBlobStoreConfig garbage = new AzureBlobStoreConfig();
        garbage.setConnectionString("this is AccountKey=TOPSECRETKEY== not a connection string");
        try (AzureBlobStoreRegistry registry = new AzureBlobStoreRegistry(Map.of("garbage", garbage), null)) {
            assertThatThrownBy(() -> registry.store(null))
                    .isInstanceOf(AzureBlobConnectorException.class)
                    .satisfies(e -> assertThat(trace(e)).doesNotContain("TOPSECRETKEY"));
        }
    }

    @Test
    void aServiceFailureOfASasStoreCarriesNoSignatureInAnyCause() {
        AzuriteSupport.ensureStarted();
        String container = AzuriteSupport.newContainer();
        String readOnly = AzuriteSupport.adminContainer(container)
                .generateSas(new BlobServiceSasSignatureValues(
                        OffsetDateTime.now(ZoneOffset.UTC).plusHours(1),
                        new BlobContainerSasPermission().setReadPermission(true)));
        String signature = readOnly.substring(readOnly.indexOf("sig=") + 4).split("&")[0];
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setEndpoint(AzuriteSupport.endpoint());
        config.setAllowInsecureHttp(true);
        config.setSasToken(readOnly);
        config.setContainer(container);
        config.setMaxTries(1);
        try (AzureBlobStoreRegistry registry = new AzureBlobStoreRegistry(Map.of("s", config), null)) {
            assertThatThrownBy(() -> registry.store(null).put(null, "k", new byte[1], null, null))
                    .isInstanceOf(AzureBlobConnectorException.class)
                    .satisfies(e -> assertThat(trace(e))
                            .doesNotContain(signature)
                            .doesNotContain(
                                    java.net.URLEncoder.encode(signature, java.nio.charset.StandardCharsets.UTF_8)));
        }
    }

    @Test
    void contentDispositionRefusesControlCharactersAndEncodesOddNames() {
        assertThat(AzureBlobStore.contentDisposition("c", "k", "report.pdf"))
                .isEqualTo("attachment; filename=\"report.pdf\"");
        assertThat(AzureBlobStore.contentDisposition("c", "k", "a\"b\\c.txt"))
                .startsWith("attachment; filename=\"abc.txt\"; filename*=UTF-8''a%22b%5Cc.txt");
        assertThat(AzureBlobStore.contentDisposition("c", "k", "Bär ü.pdf"))
                .isEqualTo("attachment; filename=\"B_r _.pdf\"; filename*=UTF-8''B%C3%A4r%20%C3%BC.pdf");
        for (String bad : new String[] {"a\r\nSet-Cookie: x", "tab\there", "nul\u0000", "del\u007f"}) {
            assertThatThrownBy(() -> AzureBlobStore.contentDisposition("c", "k", bad))
                    .isInstanceOf(AzureBlobConnectorException.class)
                    .hasMessageContaining("control characters");
        }
    }
}

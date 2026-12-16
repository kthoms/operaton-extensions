/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.gcs.GcsResults.SignedUrlResult;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The ways to authenticate and to sign, without a call to the service (signing is local). */
class GcsCredentialsTest {

    private static final String USER_CREDENTIALS =
            "{\"type\":\"authorized_user\",\"client_id\":\"c\",\"client_secret\":\"s\",\"refresh_token\":\"r\"}";

    private static GcsStoreConfig base() {
        GcsStoreConfig config = new GcsStoreConfig();
        config.setEndpoint("http://127.0.0.1:4443");
        config.setBucket("docs");
        return config;
    }

    @Test
    void aServiceAccountKeyFileAuthenticatesAndSigns(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("key.json");
        Files.writeString(file, FakeGcsSupport.signingKeyJson());
        GcsStoreConfig config = base();
        config.setCredentialsFile(file.toString());
        try (GcsStoreRegistry registry = new GcsStoreRegistry(Map.of("file", config), null)) {
            SignedUrlResult signed = registry.store(null).signedUrl(null, "a.txt", "GET", null, null, null);

            assertThat(signed.signedBy()).isEqualTo(FakeGcsSupport.SIGNER_EMAIL);
            assertThat(SignedUrlVerifier.verify("GET", signed.url(), Map.of(), FakeGcsSupport.signingPublicKey()))
                    .isTrue();
        }
    }

    @Test
    void aMissingKeyFileNamesTheStoreAndThePath(@TempDir Path dir) {
        GcsStoreConfig config = base();
        config.setCredentialsFile(dir.resolve("absent.json").toString());
        try (GcsStoreRegistry registry = new GcsStoreRegistry(Map.of("file", config), null)) {
            assertThatThrownBy(() -> registry.store(null))
                    .isInstanceOf(GcsConnectorException.class)
                    .hasMessageContaining("Google Cloud Storage store 'file'")
                    .hasMessageContaining("credentials-file")
                    .hasMessageContaining("absent.json")
                    .hasMessageContaining("does not exist");
        }
    }

    @Test
    void keyContentThatIsNotJsonFailsLoudly() {
        GcsStoreConfig config = base();
        config.setCredentialsJson("this is not json");
        try (GcsStoreRegistry registry = new GcsStoreRegistry(Map.of("bad", config), null)) {
            assertThatThrownBy(() -> registry.store(null))
                    .isInstanceOf(GcsConnectorException.class)
                    .hasMessageContaining("Google Cloud Storage store 'bad': cannot load the credentials")
                    .hasMessageContaining("credentials-json");
        }
    }

    @Test
    void signingCredentialsThatCannotSignAreRefusedWhenTheStoreIsCreated() {
        GcsStoreConfig config = base();
        config.setAnonymous(true);
        config.setSigningCredentialsJson(USER_CREDENTIALS);
        try (GcsStoreRegistry registry = new GcsStoreRegistry(Map.of("user", config), null)) {
            assertThatThrownBy(() -> registry.store(null))
                    .isInstanceOf(GcsConnectorException.class)
                    .hasMessageContaining("Google Cloud Storage store 'user'")
                    .hasMessageContaining("the signing credentials are not a service account key");
        }
    }

    @Test
    void userCredentialsAuthenticateButCannotSign() {
        GcsStoreConfig config = base();
        config.setCredentialsJson(USER_CREDENTIALS);
        try (GcsStoreRegistry registry = new GcsStoreRegistry(Map.of("user", config), null)) {
            assertThatThrownBy(() -> registry.store(null).signedUrl(null, "a.txt", "GET", null, null, null))
                    .isInstanceOf(GcsConnectorException.class)
                    .hasMessageContaining("has credentials of type UserCredentials, which cannot sign")
                    .hasMessageContaining("service account key");
        }
    }

    @Test
    void theSigningKeyWinsOverTheStoresOwnCredentials() {
        GcsStoreConfig config = base();
        config.setCredentialsJson(USER_CREDENTIALS);
        config.setSigningCredentialsJson(FakeGcsSupport.signingKeyJson());
        try (GcsStoreRegistry registry = new GcsStoreRegistry(Map.of("both", config), null)) {
            SignedUrlResult signed = registry.store(null).signedUrl(null, "a.txt", "GET", null, null, null);

            assertThat(signed.signedBy()).isEqualTo(FakeGcsSupport.SIGNER_EMAIL);
        }
    }

    /**
     * Application Default Credentials: with nothing configured the SDK looks for the well-known gcloud file below
     * {@code user.home} (when {@code GOOGLE_APPLICATION_CREDENTIALS} is not set), which the test points at a
     * throwaway key. It proves that a store without credentials settings takes the ADC and that a service account
     * found that way signs; the metadata server and the IAM signing of Google Cloud are not reachable here.
     */
    @Test
    void applicationDefaultCredentialsAreUsedWhenNothingIsConfigured(@TempDir Path home) throws IOException {
        Path gcloud = Files.createDirectories(home.resolve(".config").resolve("gcloud"));
        Files.writeString(gcloud.resolve("application_default_credentials.json"), FakeGcsSupport.signingKeyJson());
        String previous = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        try (GcsStoreRegistry registry = new GcsStoreRegistry(Map.of("adc", adcStore()), null)) {
            SignedUrlResult signed = registry.store(null).signedUrl(null, "a.txt", "GET", null, null, null);

            assertThat(signed.signedBy()).isEqualTo(FakeGcsSupport.SIGNER_EMAIL);
        } finally {
            System.setProperty("user.home", previous);
        }
    }

    private static GcsStoreConfig adcStore() {
        GcsStoreConfig config = new GcsStoreConfig();
        config.setBucket("docs");
        return config;
    }
}

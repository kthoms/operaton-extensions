/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Secrets never reach a message or a cause chain (README: credentials, key material and tokens). */
class RedactionTest {

    private static final String KEY = "-----BEGIN PRIVATE KEY-----\nMIIEvQSECRETMATERIAL\n-----END PRIVATE KEY-----\n";

    @Test
    void aNullStaysNull() {
        assertThat(BigqueryConnection.redact(null)).isNull();
        assertThat(BigqueryConnection.sanitized(null)).isNull();
    }

    @Test
    void bearerTokensAndAccessTokensAreRedacted() {
        String out = BigqueryConnection.redact(
                "401 Authorization: Bearer ya29.SECRETTOKEN and {\"access_token\": \"ya29.OTHERSECRET\"}");
        assertThat(out)
                .doesNotContain("SECRETTOKEN")
                .doesNotContain("OTHERSECRET")
                .contains("REDACTED");
    }

    @Test
    void aPrivateKeyIsRedactedAlsoWhenTheEndMarkerIsMissing() {
        assertThat(BigqueryConnection.redact("key=" + KEY)).doesNotContain("SECRETMATERIAL");
        assertThat(BigqueryConnection.redact("{\"private_key\": \"" + KEY.substring(0, 40) + "SECRETMATERIAL"))
                .doesNotContain("SECRETMATERIAL");
    }

    @Test
    void aTextWithoutSecretsIsUnchanged() {
        assertThat(BigqueryConnection.redact("load failed: HTTP 503 reason=backendError"))
                .isEqualTo("load failed: HTTP 503 reason=backendError");
    }

    @Test
    void theSanitizedChainKeepsClassAndStackButNotTheSecret() {
        Exception inner = new IllegalStateException("Bearer ya29.INNERSECRET");
        Exception outer = new RuntimeException("wrap " + KEY, inner);
        Throwable copy = BigqueryConnection.sanitized(outer);

        assertThat(copy.getMessage()).startsWith("java.lang.RuntimeException").doesNotContain("SECRETMATERIAL");
        assertThat(copy.getCause().getMessage())
                .contains("java.lang.IllegalStateException")
                .doesNotContain("INNERSECRET");
        assertThat(copy.getStackTrace()).isEqualTo(outer.getStackTrace());
    }

    @Test
    void malformedCredentialsJsonFailsLoudlyWithoutEchoingTheValue() {
        BigqueryConnectionConfig config = new BigqueryConnectionConfig();
        config.setProjectId("my-project");
        config.setCredentialsJson("{\"type\":\"service_account\",\"private_key\":\"" + KEY.replace("\n", "\\n") + "\"");
        assertThatThrownBy(() -> new BigqueryConnection("main", config))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("cannot load the credentials (credentials-json)")
                .satisfies(e -> {
                    assertThat(e.getMessage()).doesNotContain("SECRETMATERIAL");
                    for (Throwable t = e.getCause(); t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain("SECRETMATERIAL");
                    }
                });
    }

    @Test
    void aMissingCredentialsFileNamesTheFile() {
        BigqueryConnectionConfig config = new BigqueryConnectionConfig();
        config.setProjectId("my-project");
        config.setCredentialsFile("/nonexistent/sa.json");
        assertThatThrownBy(() -> new BigqueryConnection("main", config))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("credentials-file /nonexistent/sa.json does not exist");
    }

    @Test
    void refreshTokensClientSecretsAndBareAccessTokensAreRedacted() {
        String out = BigqueryConnection.redact(
                "{\"refresh_token\": \"1//REFRESHSECRET\", \"client_secret\": \"CLIENTSECRET\"}"
                        + " refresh_token=1//FORMSECRET&x=1 token ya29.BARESECRET-x_y.z expired");
        assertThat(out)
                .doesNotContain("REFRESHSECRET")
                .doesNotContain("CLIENTSECRET")
                .doesNotContain("FORMSECRET")
                .doesNotContain("BARESECRET")
                .contains("ya29.REDACTED")
                .contains("expired");
    }

    @Test
    void credentialsOtherThanAServiceAccountKeyAreRefusedNamingOnlyTheType() {
        String externalAccount = "{\"type\":\"external_account\",\"audience\":\"//iam.googleapis.com/AUDIENCESECRET\","
                + "\"subject_token_type\":\"urn:ietf:params:oauth:token-type:jwt\",\"token_url\":"
                + "\"https://sts.googleapis.com/v1/token\",\"credential_source\":{\"file\":\"/etc/SOURCESECRET\"}}";
        BigqueryConnectionConfig config = new BigqueryConnectionConfig();
        config.setProjectId("my-project");
        config.setCredentialsJson(externalAccount);
        assertThatThrownBy(() -> new BigqueryConnection("main", config))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("credentials-json must be a service account key")
                .hasMessageContaining("it has type 'external_account'")
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain("AUDIENCESECRET")
                        .doesNotContain("SOURCESECRET"));

        config.setCredentialsJson("{\"type\":\"authorized_user\",\"refresh_token\":\"REFRESHSECRET\"}");
        assertThatThrownBy(() -> new BigqueryConnection("main", config))
                .hasMessageContaining("it has type 'authorized_user'")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("REFRESHSECRET"));

        config.setCredentialsJson("{\"type\":\"<script>SECRET</script>\"}");
        assertThatThrownBy(() -> new BigqueryConnection("main", config))
                .hasMessageContaining("it has an unrecognised type")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SECRET</script>"));
    }

    @Test
    void anExternalAccountCredentialsFileIsRefusedToo(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws java.io.IOException {
        java.nio.file.Path file = dir.resolve("wif.json");
        java.nio.file.Files.writeString(
                file,
                "{\"type\":\"external_account\",\"credential_source\":{\"url\":"
                        + "\"http://169.254.169.254/URLSECRET\"}}");
        BigqueryConnectionConfig config = new BigqueryConnectionConfig();
        config.setProjectId("my-project");
        config.setCredentialsFile(file.toString());
        assertThatThrownBy(() -> new BigqueryConnection("main", config))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("credentials-file must be a service account key")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("URLSECRET"));
    }
}

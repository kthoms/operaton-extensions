/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The JWT assertion of https://developers.google.com/identity/protocols/oauth2/service-account#httprest */
class ServiceAccountKeyTest {

    @Test
    void signsAnRs256AssertionWithTheDocumentedClaims() throws Exception {
        ServiceAccountKey key = ServiceAccountKey.parse(Fixture.keyJson("https://oauth2.googleapis.com/token"), null);

        String jwt = key.assertion(
                List.of(GoogleAccountConfig.SCOPE_SHEETS, GoogleAccountConfig.SCOPE_DRIVE),
                "alice@example.com",
                1_700_000_000L);

        String[] parts = jwt.split("\\.");
        assertThat(parts).hasSize(3);
        Map<String, Object> header = Json.readObject(decode(parts[0]));
        Map<String, Object> claims = Json.readObject(decode(parts[1]));
        assertThat(header)
                .containsEntry("alg", "RS256")
                .containsEntry("typ", "JWT")
                .containsEntry("kid", "0123456789abcdef");
        assertThat(claims)
                .containsEntry("iss", Fixture.CLIENT_EMAIL)
                .containsEntry("sub", "alice@example.com")
                .containsEntry(
                        "scope", "https://www.googleapis.com/auth/spreadsheets https://www.googleapis.com/auth/drive")
                .containsEntry("aud", "https://oauth2.googleapis.com/token")
                .containsEntry("iat", 1_700_000_000L)
                .containsEntry("exp", 1_700_003_600L);
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(Fixture.KEY_PAIR.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verifier.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();
    }

    @Test
    void omitsTheSubjectWithoutDelegationAndHonoursTheTokenUriOverride() {
        ServiceAccountKey key =
                ServiceAccountKey.parse(Fixture.keyJson("https://oauth2.googleapis.com/token"), "http://localhost:1/t");

        Map<String, Object> claims =
                Json.readObject(decode(key.assertion(List.of("s"), null, 5).split("\\.")[1]));

        assertThat(claims).doesNotContainKey("sub").containsEntry("aud", "http://localhost:1/t");
    }

    @Test
    void usesTheDefaultTokenEndpointWhenTheKeyNamesNone() {
        String json = Fixture.keyJson("x").replace(",\"token_uri\":\"x\"", "");
        ServiceAccountKey key = ServiceAccountKey.parse(json, null);

        assertThat(key.tokenUri()).isEqualTo("https://oauth2.googleapis.com/token");
    }

    @Test
    void rejectsKeysThatAreNotUsableWithoutEchoingKeyMaterial() {
        assertThatThrownBy(() -> ServiceAccountKey.parse("not json -----BEGIN PRIVATE KEY-----", null))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessage("The service account key is not valid JSON");
        assertThatThrownBy(() -> ServiceAccountKey.parse("{\"type\":\"authorized_user\"}", null))
                .hasMessageContaining("is not a service account key");
        assertThatThrownBy(() -> ServiceAccountKey.parse("{\"type\":\"service_account\",\"private_key\":\"x\"}", null))
                .hasMessageContaining("no 'client_email'");
        assertThatThrownBy(() -> ServiceAccountKey.parse("{\"client_email\":\"a@b\"}", null))
                .hasMessageContaining("no 'private_key'");
        assertThatThrownBy(() ->
                        ServiceAccountKey.parse("{\"client_email\":\"a@b\",\"private_key\":\"SECRET-ish\"}", null))
                .hasMessageContaining("PKCS#8 PEM")
                .hasMessageNotContaining("SECRET-ish");
        assertThatThrownBy(() -> ServiceAccountKey.parse(
                        "{\"client_email\":\"a@b\",\"private_key\":\"-----BEGIN PRIVATE KEY-----\\nQUJD\\n-----END PRIVATE KEY-----\"}",
                        null))
                .hasMessageContaining("not a valid RSA private key");
    }

    @Test
    void toStringShowsNoKeyMaterial() {
        ServiceAccountKey key = ServiceAccountKey.parse(Fixture.keyJson("https://t"), null);

        assertThat(key.toString())
                .contains(Fixture.CLIENT_EMAIL)
                .doesNotContain("BEGIN")
                .doesNotContain("MII");
    }

    private static String decode(String part) {
        return new String(Base64.getUrlDecoder().decode(part), StandardCharsets.UTF_8);
    }
}

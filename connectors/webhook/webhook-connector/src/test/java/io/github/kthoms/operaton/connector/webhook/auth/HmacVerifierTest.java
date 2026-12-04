/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.webhook.RequestRejectedException;
import io.github.kthoms.operaton.connector.webhook.WebhookPreset;
import io.github.kthoms.operaton.connector.webhook.WebhookRequest;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Known-vector tests; the expected signatures come from the GitHub docs, RFC 2202/4231 and from openssl. */
class HmacVerifierTest {

    private static final Instant NOW = Instant.ofEpochSecond(1_700_000_000L);
    private static final String GITHUB_SECRET = "It's a Secret to Everybody";
    private static final String GITHUB_SIG = "sha256=757107ea0eb2509fc211221cce984b8a37570b6d7586c22c46f4379c8b043e17";
    private static final String STRIPE_BODY = "{\"id\":\"evt_1\",\"type\":\"payment_succeeded\"}";
    private static final String STRIPE_SIG = "ac93d923ef170267945d1aa3429f82802024c8c0c14bfb9591b2d5e946559f8e";

    private static WebhookRequest.Builder request(String body) {
        return WebhookRequest.builder("r").body(body);
    }

    private static void assertRejected(Runnable call, int status, String code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(RequestRejectedException.class, e -> {
            assertThat(e.status()).isEqualTo(status);
            assertThat(e.code()).isEqualTo(code);
        });
    }

    @Test
    void githubDocumentationVector() {
        HmacVerifier v = HmacVerifier.builder()
                .preset(WebhookPreset.GITHUB)
                .secret(GITHUB_SECRET)
                .build();
        assertThatCode(() -> v.verify(
                        request("Hello, World!")
                                .header("X-Hub-Signature-256", GITHUB_SIG)
                                .build(),
                        NOW))
                .doesNotThrowAnyException();
    }

    @Test
    void githubRejectsTamperedBodyWrongSecretAndMissingPrefix() {
        HmacVerifier v = HmacVerifier.builder()
                .preset(WebhookPreset.GITHUB)
                .secret(GITHUB_SECRET)
                .build();
        assertRejected(
                () -> v.verify(
                        request("Hello, World?")
                                .header("X-Hub-Signature-256", GITHUB_SIG)
                                .build(),
                        NOW),
                403,
                "invalid_signature");
        HmacVerifier other = HmacVerifier.builder()
                .preset(WebhookPreset.GITHUB)
                .secret("other")
                .build();
        assertRejected(
                () -> other.verify(
                        request("Hello, World!")
                                .header("X-Hub-Signature-256", GITHUB_SIG)
                                .build(),
                        NOW),
                403,
                "invalid_signature");
        assertRejected(
                () -> v.verify(
                        request("Hello, World!")
                                .header("X-Hub-Signature-256", GITHUB_SIG.substring(7))
                                .build(),
                        NOW),
                403,
                "invalid_signature");
        assertRejected(
                () -> v.verify(
                        request("Hello, World!")
                                .header("X-Hub-Signature-256", "sha256=zz")
                                .build(),
                        NOW),
                403,
                "invalid_signature");
    }

    @Test
    void missingHeaderIs401() {
        HmacVerifier v = HmacVerifier.builder()
                .preset(WebhookPreset.GITHUB)
                .secret(GITHUB_SECRET)
                .build();
        assertRejected(() -> v.verify(request("x").build(), NOW), 401, "missing_signature");
    }

    @Test
    void rfcVectorsSha256AndSha1() {
        HmacVerifier sha256 =
                HmacVerifier.builder().secret("Jefe").header("Sig").build();
        assertThatCode(() -> sha256.verify(
                        request("what do ya want for nothing?")
                                .header("Sig", "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843")
                                .build(),
                        NOW))
                .doesNotThrowAnyException();
        HmacVerifier sha1 = HmacVerifier.builder()
                .secret("Jefe")
                .header("Sig")
                .algorithm(HmacAlgorithm.parse("HmacSHA1"))
                .build();
        assertThatCode(() -> sha1.verify(
                        request("what do ya want for nothing?")
                                .header("Sig", "EFFCDF6AE5EB2FA2D27416D5F184DF9C259A7C79")
                                .build(),
                        NOW))
                .doesNotThrowAnyException();
    }

    @Test
    void base64Encoding() {
        HmacVerifier v = HmacVerifier.builder()
                .secret("shop_secret")
                .header("X-Shopify-Hmac-Sha256")
                .encoding(SignatureEncoding.BASE64)
                .build();
        assertThatCode(() -> v.verify(
                        request(STRIPE_BODY)
                                .header("X-Shopify-Hmac-Sha256", "jD7QPfg9C9yVUT56YaYGMlCnSlwOZ7A8uw9dFZn1ueA=")
                                .build(),
                        NOW))
                .doesNotThrowAnyException();
    }

    @Test
    void stripeVectorAndReplayProtection() {
        HmacVerifier v = HmacVerifier.builder()
                .preset(WebhookPreset.STRIPE)
                .secret("whsec_test_secret")
                .build();
        WebhookRequest ok = request(STRIPE_BODY)
                .header("Stripe-Signature", "t=1700000000,v1=" + STRIPE_SIG)
                .build();
        assertThatCode(() -> v.verify(ok, NOW)).doesNotThrowAnyException();
        assertThatCode(() -> v.verify(ok, NOW.plusSeconds(299))).doesNotThrowAnyException();
        assertRejected(() -> v.verify(ok, NOW.plusSeconds(301)), 403, "timestamp_out_of_tolerance");
        assertRejected(() -> v.verify(ok, NOW.minusSeconds(301)), 403, "timestamp_out_of_tolerance");
    }

    @Test
    void stripeAcceptsAnyV1AndRejectsMalformedOrForged() {
        HmacVerifier v = HmacVerifier.builder()
                .preset(WebhookPreset.STRIPE)
                .secret("whsec_test_secret")
                .build();
        assertThatCode(() -> v.verify(
                        request(STRIPE_BODY)
                                .header(
                                        "Stripe-Signature",
                                        "t=1700000000,v0=aa,v1=" + "00".repeat(32) + ",v1=" + STRIPE_SIG)
                                .build(),
                        NOW))
                .doesNotThrowAnyException();
        assertRejected(
                () -> v.verify(
                        request(STRIPE_BODY)
                                .header("Stripe-Signature", "v1=" + STRIPE_SIG)
                                .build(),
                        NOW),
                403,
                "invalid_signature");
        assertRejected(
                () -> v.verify(
                        request(STRIPE_BODY + " ")
                                .header("Stripe-Signature", "t=1700000000,v1=" + STRIPE_SIG)
                                .build(),
                        NOW),
                403,
                "invalid_signature");
        assertRejected(
                () -> v.verify(
                        request(STRIPE_BODY)
                                .header("Stripe-Signature", "t=abc,v1=" + STRIPE_SIG)
                                .build(),
                        NOW),
                403,
                "invalid_timestamp");
    }

    @Test
    void timestampTemplateAndRotation() {
        // Slack-like: v0=<hex of HMAC("v0:<ts>:<body>")>; computed with openssl for secret "k"
        String body = "a=b";
        HmacVerifier v = HmacVerifier.builder()
                .secret("old")
                .secret("k")
                .header("Sig")
                .prefix("v0=")
                .timestampHeader("Ts")
                .signedPayload("v0:{timestamp}:{body}")
                .tolerance(Duration.ofMinutes(5))
                .build();
        String sig = SignatureFixtures.hmacHex("k", "v0:1700000000:a=b");
        assertThatCode(() -> v.verify(
                        request(body)
                                .header("Sig", "v0=" + sig)
                                .header("Ts", "1700000000")
                                .build(),
                        NOW))
                .doesNotThrowAnyException();
        assertRejected(() -> v.verify(request(body).header("Sig", "v0=" + sig).build(), NOW), 401, "missing_timestamp");
    }

    @Test
    void invalidConfigurationFailsOnBuild() {
        assertThatThrownBy(() -> HmacVerifier.builder().header("h").build())
                .hasMessageContaining("at least one secret");
        assertThatThrownBy(() -> HmacVerifier.builder().secret("s").build()).hasMessageContaining("signature header");
        assertThatThrownBy(() -> HmacVerifier.builder()
                        .secret("s")
                        .header("h")
                        .tolerance(Duration.ofSeconds(5))
                        .build())
                .hasMessageContaining("timestamp header");
        assertThatThrownBy(() -> HmacAlgorithm.parse("md5")).hasMessageContaining("unsupported");
    }

    @Test
    void toStringNeverContainsTheSecret() {
        HmacVerifier v =
                HmacVerifier.builder().secret("super-secret-value").header("h").build();
        assertThat(v.toString()).doesNotContain("super-secret-value");
        TokenVerifier t = TokenVerifier.builder().token("tok-secret-value").build();
        assertThat(t.toString()).doesNotContain("tok-secret-value");
    }
}

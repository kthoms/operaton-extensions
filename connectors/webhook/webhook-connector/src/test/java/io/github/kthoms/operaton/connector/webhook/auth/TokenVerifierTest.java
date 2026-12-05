/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.webhook.RequestRejectedException;
import io.github.kthoms.operaton.connector.webhook.WebhookRequest;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TokenVerifierTest {

    private final TokenVerifier bearer =
            TokenVerifier.builder().token("s3cret").token("old").build();

    private void verify(WebhookRequest.Builder b) {
        bearer.verify(b.build(), Instant.now());
    }

    @Test
    void acceptsBearerTokenAndRotatedToken() {
        assertThatCode(() -> verify(WebhookRequest.builder("r").header("Authorization", "Bearer s3cret")))
                .doesNotThrowAnyException();
        assertThatCode(() -> verify(WebhookRequest.builder("r").header("authorization", "bearer old")))
                .doesNotThrowAnyException();
    }

    @Test
    void missingIs401WithChallengeAndWrongIs403() {
        assertThatThrownBy(() -> verify(WebhookRequest.builder("r")))
                .isInstanceOfSatisfying(RequestRejectedException.class, e -> {
                    assertThat(e.status()).isEqualTo(401);
                    assertThat(e.headers()).containsEntry("WWW-Authenticate", "Bearer");
                });
        assertThatThrownBy(() -> verify(WebhookRequest.builder("r").header("Authorization", "Bearer nope")))
                .isInstanceOfSatisfying(RequestRejectedException.class, e -> {
                    assertThat(e.status()).isEqualTo(403);
                    assertThat(e.getMessage()).doesNotContain("s3cret");
                });
        assertThatThrownBy(() -> verify(WebhookRequest.builder("r").header("Authorization", "Basic s3cret")))
                .isInstanceOfSatisfying(
                        RequestRejectedException.class,
                        e -> assertThat(e.status()).isEqualTo(401));
    }

    @Test
    void customHeaderWithoutPrefix() {
        TokenVerifier gitlab = TokenVerifier.builder()
                .header("X-Gitlab-Token")
                .prefix("")
                .token("abc")
                .build();
        gitlab.verify(
                WebhookRequest.builder("r").header("X-Gitlab-Token", "abc").build(), Instant.now());
        assertThatThrownBy(() -> gitlab.verify(
                        WebhookRequest.builder("r")
                                .header("X-Gitlab-Token", "abd")
                                .build(),
                        Instant.now()))
                .isInstanceOf(RequestRejectedException.class);
    }

    @Test
    void emptyTokenIsRefusedAtBuild() {
        assertThatThrownBy(() -> TokenVerifier.builder().token("").build()).hasMessageContaining("empty");
        assertThatThrownBy(() -> TokenVerifier.builder().build()).hasMessageContaining("at least one token");
    }
}

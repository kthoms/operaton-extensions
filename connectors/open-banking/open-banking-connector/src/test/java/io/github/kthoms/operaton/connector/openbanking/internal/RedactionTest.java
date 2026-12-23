/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The records that carry tokens and secrets never print them: a future {@code LOG.debug("{}", request)} or an
 * assertion message would otherwise write them to a log.
 */
class RedactionTest {

    @Test
    void aRequestPrintsNeitherItsHeaderValuesNorItsBodyNorItsQuery() {
        Http.Request request = new Http.Request(
                "POST",
                URI.create("https://api.tink.com/api/v1/oauth/token?code=query-code-1"),
                Map.of("Authorization", "Bearer bearer-token-1"),
                "client_secret=client-secret-1&grant_type=client_credentials",
                "application/x-www-form-urlencoded",
                false,
                Set.of());

        assertThat(request.toString())
                .contains("POST https://api.tink.com/api/v1/oauth/token")
                .contains("Authorization")
                .doesNotContain("bearer-token-1")
                .doesNotContain("client-secret-1")
                .doesNotContain("query-code-1");
    }

    @Test
    void aReplyPrintsItsStatusAndKeysButNoValue() {
        Http.Reply reply = new Http.Reply(200, Map.of("access", "access-token-1", "refresh", "refresh-token-1"));

        assertThat(reply.toString())
                .contains("200")
                .contains("access")
                .doesNotContain("access-token-1")
                .doesNotContain("refresh-token-1");
    }

    @Test
    void aCachedTokenNeverPrintsItsValue() {
        assertThat(new TokenCache.Token("cached-token-1", Instant.EPOCH).toString())
                .doesNotContain("cached-token-1")
                .contains("1970-01-01T00:00:00Z");
    }
}

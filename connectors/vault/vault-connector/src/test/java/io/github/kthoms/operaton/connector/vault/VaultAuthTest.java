/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The AppRole login: the cached token, its refresh after four fifths of the lease, broken answers. */
class VaultAuthTest {

    private final FakeVault fake = new FakeVault();
    private final AtomicLong nanos = new AtomicLong();

    @AfterEach
    void stop() {
        fake.close();
    }

    private VaultAuth auth() {
        VaultConnectionConfig config = new VaultConnectionConfig();
        config.setAddress(fake.address());
        config.setAuthMethod("AppRole");
        config.getApprole().setRoleId("role-1");
        config.getApprole().setSecretId("secret-id-1");
        config.validate("default");
        return new VaultAuth("default", config, new VaultHttp("default", config, Clock.systemUTC()), nanos::get);
    }

    private static Instant deadline() {
        return Instant.now().plusSeconds(10);
    }

    private long logins() {
        return fake.requests.stream()
                .filter(r -> r.path().equals("/v1/auth/approle/login"))
                .count();
    }

    @Test
    void logsInOnceAndAgainAfterFourFifthsOfTheLease() {
        fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"client_token\":\"hvs.one\",\"lease_duration\":100}}");
        VaultAuth auth = auth();

        assertThat(auth.token(deadline())).isEqualTo("hvs.one");
        assertThat(auth.token(deadline())).isEqualTo("hvs.one");
        assertThat(logins()).isEqualTo(1);
        assertThat(fake.requests.get(0).body()).isEqualTo("{\"role_id\":\"role-1\",\"secret_id\":\"secret-id-1\"}");
        assertThat(fake.requests.get(0).headers()).doesNotContainKey("X-Vault-Token");

        nanos.set(79_999_999_999L);
        auth.token(deadline());
        assertThat(logins()).isEqualTo(1);
        nanos.set(80_000_000_000L);
        auth.token(deadline());
        assertThat(logins()).isEqualTo(2);
    }

    @Test
    void aLeaseOfZeroNeverExpiresButARefusedTokenIsReplaced() {
        fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"client_token\":\"hvs.forever\",\"lease_duration\":0}}");
        VaultAuth auth = auth();

        String token = auth.token(deadline());
        nanos.set(Long.MAX_VALUE / 4);
        auth.token(deadline());
        assertThat(logins()).isEqualTo(1);

        auth.invalidate("hvs.other");
        auth.token(deadline());
        assertThat(logins()).isEqualTo(1);
        auth.invalidate(token);
        auth.token(deadline());
        assertThat(logins()).isEqualTo(2);
        assertThat(auth.canRenew()).isTrue();
    }

    @Test
    void aLoginAnswerWithoutTokenOrLeaseFails() {
        fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"lease_duration\":10}}");
        assertThatThrownBy(() -> auth().token(deadline()))
                .isInstanceOf(VaultException.class)
                .hasMessage("Vault AppRole login at auth/approle (connection 'default'): the answer has no"
                        + " auth.client_token");

        fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"client_token\":\"t\",\"lease_duration\":-1}}");
        assertThatThrownBy(() -> auth().token(deadline()))
                .hasMessage("Vault AppRole login at auth/approle (connection 'default'): the answer has no valid"
                        + " auth.lease_duration");

        fake.on("/v1/auth/approle/login", 400, "{\"errors\":[\"invalid role or secret ID\"]}");
        assertThatThrownBy(() -> auth().token(deadline()))
                .isInstanceOf(VaultApiException.class)
                .hasMessage("Vault AppRole login at auth/approle (connection 'default') failed with HTTP 400: invalid"
                        + " role or secret ID")
                .hasMessageNotContaining("secret-id-1");
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
import io.nats.client.Options;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Validation and secrecy of the server settings; no server needed. */
class ServerConfigTest {

    @Test
    void credentialsInAUrlAreNeverDescribed() {
        ServerConfig config = ServerConfig.builder("main")
                .urls(List.of("nats://alice:s3cr3t@host1:4222", "nats://host2:4222"))
                .build();

        assertThat(config.describe()).contains("host1").contains("host2").doesNotContain("s3cr3t");
        assertThat(config.toString()).doesNotContain("s3cr3t").doesNotContain("alice");
    }

    /** Every URL form: a host with '_', IPv6, no scheme, escaped and reserved characters, a token, several URLs. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "nats://alice:s3cr3t@[::1]:4222|[::1]",
                "tls://tok-s3cr3t@host2:4222|host2",
                "nats://alice:p%40s3cr3t@host3:4222|host3",
                "nats://alice:s3cr3t@host4|host4",
                "alice:s3cr3t@host5:4222|host5",
                "nats://alice:p%2Fs3cr3t@host6:4222|host6"
            })
    void credentialsAreNeverDescribedForAnyUrlForm(String url, String host) {
        ServerConfig config = ServerConfig.builder("main").url(url).build();

        assertThat(config.describe())
                .contains(host)
                .doesNotContain("s3cr3t")
                .doesNotContain("cr3t")
                .doesNotContain("alice")
                .doesNotContain("tok-");
        assertThat(config.toString()).doesNotContain("cr3t").doesNotContain("alice");
    }

    @Test
    void credentialsOfSeveralUrlsAreNeverDescribed() {
        ServerConfig config = ServerConfig.builder("main")
                .urls(List.of(
                        "nats://alice:s3cr3t@h1:4222", "nats://bob:hunter2@[::1]:4222", "nats://carol:pw@h3:4222"))
                .build();

        assertThat(config.describe())
                .contains("h1")
                .contains("[::1]")
                .contains("h3")
                .doesNotContain("s3cr3t")
                .doesNotContain("hunter2")
                .doesNotContain("pw")
                .doesNotContain("alice")
                .doesNotContain("bob")
                .doesNotContain("carol");
    }

    /** A URL the library cannot parse is refused without quoting it: the library's message shows the password. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "nats://alice:s3/cr3t@host:4222",
                "nats://alice:s3@cr3t@host:4222",
                "nats://alice:s3cr3t@host_1:4222",
                "nats://alice:s3cr3t@ho st:4222"
            })
    void aUrlThatCannotBeParsedIsRejectedWithoutQuotingIt(String url) {
        assertThatThrownBy(() -> ServerConfig.builder("main").url(url).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'main'")
                .hasMessageContaining("url is not valid")
                .hasMessageNotContaining("cr3t")
                .hasMessageNotContaining("alice")
                .hasNoCause();
    }

    /** opentls:// is TLS without any verification: rejected unless explicitly allowed. */
    @Test
    void anOpenTlsUrlIsRejectedUnlessExplicitlyAllowed() {
        assertThatThrownBy(() ->
                        ServerConfig.builder("main").url("opentls://host:4222").build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'main'")
                .hasMessageContaining("opentls")
                .hasMessageContaining("allowInsecureTls");
        assertThatThrownBy(() -> ServerConfig.builder("main")
                        .urls(List.of("tls://ok:4222", "OPENTLS://host:4222"))
                        .build())
                .hasMessageContaining("opentls");
        // also through prepared options and the record's own constructor: the check is not bypassable
        Options open = new Options.Builder().server("opentls://host:4222").build();
        assertThatThrownBy(() -> ServerConfig.builder("main").options(open).build())
                .hasMessageContaining("opentls");
        assertThatThrownBy(() -> new ServerConfig("main", open, Duration.ofSeconds(1)))
                .hasMessageContaining("opentls");

        ServerConfig allowed = ServerConfig.builder("main")
                .url("opentls://host:4222")
                .allowInsecureTls(true)
                .build();
        assertThat(allowed.allowInsecureTls()).isTrue();
        assertThat(ServerConfig.builder("main").url("tls://host:4222").build().allowInsecureTls())
                .isFalse();
    }

    @Test
    void builtOptionsReconnectForeverAndReportNoResponders() {
        ServerConfig config = ServerConfig.builder("main")
                .url("nats://localhost:4222")
                .username("u")
                .password("p")
                .connectionTimeout(Duration.ofSeconds(3))
                .build();

        assertThat(config.options().getMaxReconnect()).isEqualTo(-1);
        assertThat(config.options().isReportNoResponders()).isTrue();
        assertThat(config.options().getConnectionTimeout()).isEqualTo(Duration.ofSeconds(3));
    }

    @Test
    void preparedOptionsAreKeptButNoRespondersAreReported() {
        Options prepared = new Options.Builder()
                .server("nats://localhost:4222")
                .maxReconnects(7)
                .build();

        ServerConfig config = ServerConfig.builder("main").options(prepared).build();

        assertThat(config.options().getMaxReconnect()).isEqualTo(7);
        assertThat(config.options().isReportNoResponders()).isTrue();
    }

    @Test
    void invalidSettingsAreRejectedWithTheServerName() {
        assertThatThrownBy(() -> ServerConfig.builder("main").build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'main'")
                .hasMessageContaining("url");
        assertThatThrownBy(() -> ServerConfig.builder(" ").url("nats://h").build())
                .hasMessageContaining("name must not be blank");
        assertThatThrownBy(() ->
                        ServerConfig.builder("a").url("nats://h").password("p").build())
                .hasMessageContaining("password needs a username");
        assertThatThrownBy(() -> ServerConfig.builder("a")
                        .url("nats://h")
                        .username("u")
                        .token("t")
                        .build())
                .hasMessageContaining("one of username/password, token or credentialsFile");
        assertThatThrownBy(() -> ServerConfig.builder("a")
                        .url("nats://h")
                        .options(new Options.Builder().build())
                        .build())
                .hasMessageContaining("cannot be combined with urls, credentials or TLS settings");
        assertThatThrownBy(() -> ServerConfig.builder("a")
                        .url("nats://h")
                        .recoveryInterval(Duration.ZERO)
                        .build())
                .hasMessageContaining("recoveryInterval must be positive");
        assertThatThrownBy(() -> ServerConfig.builder("a")
                        .url("nats://h")
                        .connectionTimeout(Duration.ofSeconds(-1))
                        .build())
                .hasMessageContaining("connectionTimeout must be positive");
    }
}

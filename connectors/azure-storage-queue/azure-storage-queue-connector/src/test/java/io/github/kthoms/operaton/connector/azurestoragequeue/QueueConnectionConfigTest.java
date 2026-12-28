/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Bounds of every setting of a connection: the value at the bound passes, one beyond fails and names the setting. */
class QueueConnectionConfigTest {

    private static QueueConnectionConfig valid() {
        QueueConnectionConfig config = new QueueConnectionConfig();
        config.setAccountName("myaccount");
        config.setAccountKey("not-a-real-key");
        return config;
    }

    private static void check(QueueConnectionConfig config) {
        config.validate("c");
    }

    @Test
    void aMinimalConfigurationIsValidAndHasSecureDefaults() {
        QueueConnectionConfig config = valid();
        check(config);
        assertThat(config.getMessageEncoding()).isEqualTo(QueueConnectionConfig.MessageEncoding.TEXT);
        assertThat(config.getCallTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(config.getMaxBodyBytes()).isEqualTo(65_536);
        assertThat(config.isAllowInsecureHttp()).isFalse();
        assertThat(config.isCreateQueues()).isFalse();
    }

    @Test
    void callTimeoutBounds() {
        for (Duration ok : new Duration[] {Duration.ofSeconds(1), Duration.ofMinutes(10)}) {
            QueueConnectionConfig config = valid();
            config.setCallTimeout(ok);
            config.setConnectTimeout(Duration.ofSeconds(1));
            config.setRetryDelay(Duration.ofMillis(500));
            check(config);
        }
        for (Duration bad :
                new Duration[] {Duration.ofMillis(999), Duration.ofMinutes(10).plusMillis(1), null}) {
            QueueConnectionConfig config = valid();
            config.setCallTimeout(bad);
            assertThatThrownBy(() -> check(config)).hasMessageContaining("call-timeout");
        }
    }

    @Test
    void maxTriesBounds() {
        for (int ok : new int[] {1, 10}) {
            QueueConnectionConfig config = valid();
            config.setMaxTries(ok);
            check(config);
        }
        for (int bad : new int[] {0, 11}) {
            QueueConnectionConfig config = valid();
            config.setMaxTries(bad);
            assertThatThrownBy(() -> check(config)).hasMessageContaining("max-tries");
        }
    }

    @Test
    void maxBodyBytesBounds() {
        for (int ok : new int[] {1, 65_536}) {
            QueueConnectionConfig config = valid();
            config.setMaxBodyBytes(ok);
            check(config);
        }
        for (int bad : new int[] {0, 65_537}) {
            QueueConnectionConfig config = valid();
            config.setMaxBodyBytes(bad);
            assertThatThrownBy(() -> check(config)).hasMessageContaining("max-body-bytes");
        }
    }

    @Test
    void maxReceiveMessagesBounds() {
        for (int ok : new int[] {1, 32}) {
            QueueConnectionConfig config = valid();
            config.setMaxReceiveMessages(ok);
            check(config);
        }
        for (int bad : new int[] {0, 33}) {
            QueueConnectionConfig config = valid();
            config.setMaxReceiveMessages(bad);
            assertThatThrownBy(() -> check(config)).hasMessageContaining("max-receive-messages");
        }
    }

    @Test
    void retryDelayMustBeLessThanTheCallTimeout() {
        QueueConnectionConfig config = valid();
        config.setCallTimeout(Duration.ofSeconds(5));
        config.setConnectTimeout(Duration.ofSeconds(5));
        config.setRetryDelay(Duration.ofSeconds(5));
        assertThatThrownBy(() -> check(config)).hasMessageContaining("retry-delay");
        config.setRetryDelay(Duration.ofMillis(4999));
        check(config);
    }

    @Test
    void connectTimeoutMustNotExceedTheCallTimeout() {
        QueueConnectionConfig config = valid();
        config.setCallTimeout(Duration.ofSeconds(5));
        config.setConnectTimeout(Duration.ofSeconds(6));
        assertThatThrownBy(() -> check(config)).hasMessageContaining("connect-timeout");
    }

    @Test
    void startupTimeoutBounds() {
        QueueConnectionConfig config = valid();
        config.setStartupTimeout(Duration.ofMinutes(10).plusMillis(1));
        assertThatThrownBy(() -> check(config)).hasMessageContaining("startup-timeout");
    }

    @Test
    void exactlyOneWayToAuthenticate() {
        QueueConnectionConfig both = valid();
        both.setConnectionString("AccountName=a;AccountKey=k");
        assertThatThrownBy(() -> check(both)).hasMessageContaining("connection-string cannot be combined");
        QueueConnectionConfig keyAndSas = valid();
        keyAndSas.setSasToken("sv=1");
        assertThatThrownBy(() -> check(keyAndSas)).hasMessageContaining("account-key cannot be combined");
        QueueConnectionConfig keyWithoutAccount = new QueueConnectionConfig();
        keyWithoutAccount.setAccountKey("k");
        assertThatThrownBy(() -> check(keyWithoutAccount)).hasMessageContaining("account-key requires account-name");
        assertThatThrownBy(() -> check(new QueueConnectionConfig()))
                .hasMessageContaining("requires endpoint or account-name");
        QueueConnectionConfig secretOnly = new QueueConnectionConfig();
        secretOnly.setAccountName("myaccount");
        secretOnly.setClientSecret("s");
        assertThatThrownBy(() -> check(secretOnly)).hasMessageContaining("tenant-id and client-id");
    }

    @Test
    void plainHttpIsOnlyForLoopbackUnlessOptedIn() {
        QueueConnectionConfig remote = valid();
        remote.setEndpoint("http://queues.example.com/acct");
        assertThatThrownBy(() -> check(remote)).hasMessageContaining("allow-insecure-http");
        remote.setAllowInsecureHttp(true);
        check(remote);
        for (String loopback :
                new String[] {"http://127.0.0.1:10001/a", "http://localhost:10001/a", "http://[::1]:10001/a"}) {
            QueueConnectionConfig config = valid();
            config.setEndpoint(loopback);
            check(config);
        }
        QueueConnectionConfig conn = new QueueConnectionConfig();
        conn.setConnectionString("DefaultEndpointsProtocol=http;AccountName=a;AccountKey=k");
        assertThatThrownBy(() -> check(conn)).hasMessageContaining("allow-insecure-http");
    }

    @Test
    void secretsNeverAppearInToStringOrMessages() {
        QueueConnectionConfig config = new QueueConnectionConfig();
        config.setConnectionString("DefaultEndpointsProtocol=http;AccountName=a;AccountKey=TOPSECRETKEY");
        assertThat(config.toString()).doesNotContain("TOPSECRETKEY");
        QueueConnectionConfig badEndpoint = valid();
        badEndpoint.setEndpoint("not a url TOPSECRETKEY");
        assertThatThrownBy(() -> check(badEndpoint)).hasMessageNotContaining("TOPSECRETKEY");
        QueueConnectionConfig key = valid();
        key.setAccountKey("TOPSECRETKEY");
        key.setMaxTries(0);
        assertThatThrownBy(() -> check(key)).hasMessageNotContaining("TOPSECRETKEY");
    }

    @Test
    void theRegistryValidatesAndKeepsASnapshot() {
        QueueConnectionConfig config = valid();
        QueueConnectionRegistry registry = new QueueConnectionRegistry(
                java.util.Map.of("a", config),
                null,
                io.github.kthoms.operaton.connector.azurestoragequeue.outbound.DeliveryFailureHandler.logging());
        config.setMaxTries(99);
        assertThat(registry.connection(null).config().getMaxTries()).isEqualTo(3);
        assertThatThrownBy(() -> registry.connection("hostile-name-SECRET"))
                .hasMessageNotContaining("hostile-name-SECRET")
                .hasMessageContaining("[a]");
        registry.close();
        assertThatThrownBy(() -> registry.connection(null)).hasMessageContaining("closed");
    }

    @Test
    void anInvalidConnectionStopsTheRegistry() {
        QueueConnectionConfig config = valid();
        config.setMaxTries(0);
        assertThatThrownBy(() -> new QueueConnectionRegistry(
                        java.util.Map.of("a", config),
                        null,
                        io.github.kthoms.operaton.connector.azurestoragequeue.outbound.DeliveryFailureHandler
                                .logging()))
                .hasMessageContaining("connection 'a'")
                .hasMessageContaining("max-tries");
        assertThatThrownBy(() -> new QueueConnectionRegistry(
                        java.util.Map.of(),
                        null,
                        io.github.kthoms.operaton.connector.azurestoragequeue.outbound.DeliveryFailureHandler
                                .logging()))
                .hasMessageContaining("No Azure Queue Storage connection configured");
    }

    @Test
    void entraCredentialsBuildWithoutNetwork() {
        var handler = io.github.kthoms.operaton.connector.azurestoragequeue.outbound.DeliveryFailureHandler.logging();
        QueueConnectionConfig service = new QueueConnectionConfig();
        service.setEndpoint("https://myaccount.queue.core.windows.net");
        service.setTenantId("11111111-2222-3333-4444-555555555555");
        service.setClientId("client");
        service.setClientSecret("TOPSECRETVALUE");
        QueueConnectionConfig managed = new QueueConnectionConfig();
        managed.setEndpoint("https://myaccount.queue.core.windows.net");
        managed.setManagedIdentity(true);
        QueueConnectionConfig defaults = new QueueConnectionConfig();
        defaults.setAccountName("myaccount");
        try (QueueConnectionRegistry registry =
                new QueueConnectionRegistry(Map.of("a", service, "b", managed, "c", defaults), "a", handler)) {
            assertThat(registry.connection("a").config().getClientSecret()).isEqualTo("TOPSECRETVALUE");
            assertThat(registry.connection("b").config().isManagedIdentity()).isTrue();
            assertThat(registry.connection("c").name()).isEqualTo("c");
        }
    }

    @Test
    void aConnectionStringThatRepeatsASettingIsRefusedWithoutEchoingIt() {
        for (String repeated : new String[] {
            "AccountName=a;AccountKey=TOPSECRETKEY;QueueEndpoint=https://a.queue.core.windows.net;QueueEndpoint=http://evil.example.com",
            "AccountName=a;accountname=b;AccountKey=TOPSECRETKEY",
            "AccountName=a;AccountKey=TOPSECRETKEY;AccountKey=OTHER"
        }) {
            QueueConnectionConfig config = new QueueConnectionConfig();
            config.setConnectionString(repeated);
            assertThatThrownBy(() -> check(config))
                    .hasMessageContaining("repeats a setting")
                    .hasMessageNotContaining("TOPSECRETKEY")
                    .hasMessageNotContaining("evil.example.com");
        }
        QueueConnectionConfig once = new QueueConnectionConfig();
        once.setConnectionString("AccountName=a;AccountKey=k;QueueEndpoint=https://a.queue.core.windows.net;");
        check(once);
    }

    @Test
    void settingsAreReadLikeTheSdkReadsThem() {
        // trimmed parts, case-sensitive keys: a key in another case is not the setting the SDK uses
        String cs =
                " AccountName=a ; queueendpoint=http://evil.example.com;QueueEndpoint = x;  DefaultEndpointsProtocol=https";
        assertThat(ConnectionStrings.setting(cs, "AccountName")).isEqualTo("a");
        assertThat(ConnectionStrings.setting(cs, "QueueEndpoint")).isNull();
        assertThat(ConnectionStrings.setting(cs, "queueendpoint")).isEqualTo("http://evil.example.com");
        assertThat(ConnectionStrings.setting(cs, "DefaultEndpointsProtocol")).isEqualTo("https");
    }

    @Test
    void anEndpointIsAnHttpOrHttpsUrlWithoutUserInfoQueryOrFragment() {
        String[][] bad = {
            {"ftp://h", "http or https"},
            {"https://u:SECRETPASS@h", "user information"},
            {"https://h/?sig=SECRETSIG", "query or fragment"},
            {"https://h/#SECRETFRAG", "query or fragment"},
            {"not a url SECRETTEXT", "valid URL"}
        };
        for (String[] row : bad) {
            QueueConnectionConfig config = valid();
            config.setEndpoint(row[0]);
            assertThatThrownBy(() -> check(config))
                    .hasMessageContaining("endpoint")
                    .hasMessageContaining(row[1])
                    .hasMessageNotContaining("SECRET")
                    .hasMessageNotContaining(row[0]);
        }
        QueueConnectionConfig authority = new QueueConnectionConfig();
        authority.setAccountName("myaccount");
        authority.setTenantId("t");
        authority.setClientId("c");
        authority.setClientSecret("s");
        authority.setAuthorityHost("ftp://login.example.com");
        assertThatThrownBy(() -> check(authority))
                .hasMessageContaining("authority-host")
                .hasMessageContaining("http or https");
        QueueConnectionConfig ok = valid();
        ok.setEndpoint("https://myaccount.queue.core.windows.net/");
        check(ok);
    }
}

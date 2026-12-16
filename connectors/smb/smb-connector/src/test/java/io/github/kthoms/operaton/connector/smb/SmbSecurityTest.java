/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Dialect, signing, encryption and authentication against a real Samba server. */
class SmbSecurityTest {

    @BeforeAll
    static void start() {
        SmbContainerSupport.ensureStarted();
    }

    @Test
    void theDefaultNegotiatesSmb3WithSigning() {
        try (SmbServer server = new SmbServer("test", SmbContainerSupport.demo());
                SmbSession session = server.open()) {
            assertThat(session.dialect()).startsWith("SMB_3");
            assertThat(session.signed()).isTrue();
            assertThat(session.encrypted()).isFalse();
        }
    }

    @Test
    void encryptDataEncryptsTheSession() {
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setEncryptData(true);
        try (SmbServer server = new SmbServer("test", config);
                SmbSession session = server.open()) {
            assertThat(session.encrypted()).isTrue();
            session.put("/encrypted-" + System.nanoTime() + ".txt", new byte[] {1, 2, 3}, false, true, true);
        }
    }

    @Test
    void theNewestDialectCanBeRequired() {
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setMinDialect("3.1.1");
        try (SmbServer server = new SmbServer("test", config);
                SmbSession session = server.open()) {
            assertThat(session.dialect()).isEqualTo("SMB_3_1_1");
        }
    }

    @Test
    void aServerThatOnlySpeaksSmb2IsRefusedByDefault() {
        SmbServerConfig config = SmbContainerSupport.smb2Only();
        try (SmbServer server = new SmbServer("legacy", config)) {
            assertThatThrownBy(server::open)
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("Cannot connect to SMB server 'legacy'");
        }
    }

    @Test
    void smb2NeedsTheExplicitOptInAndThenWorks() {
        SmbServerConfig config = SmbContainerSupport.smb2Only();
        config.setMinDialect("2.1");
        assertThatThrownBy(() -> new SmbServer("legacy", config)).hasMessageContaining("allow-smb2=true");
        config.setAllowSmb2(true);
        try (SmbServer server = new SmbServer("legacy", config);
                SmbSession session = server.open()) {
            assertThat(session.dialect()).isEqualTo("SMB_2_1");
        }
    }

    @Test
    void aWrongPasswordIsRefusedWithoutEchoingIt() {
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setPassword("not-the-password-0815");
        try (SmbServer server = new SmbServer("test", config)) {
            assertThatThrownBy(server::open)
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("Authentication to SMB server 'test'")
                    .hasMessageContaining("rejected the configured credentials")
                    .satisfies(e -> assertThat(stackText(e)).doesNotContain("not-the-password-0815"));
        }
    }

    @Test
    void aUserWithoutAccessToTheShareIsRefused() {
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setUsername(SmbContainerSupport.OTHER_USER);
        config.setPassword(SmbContainerSupport.OTHER_PASSWORD);
        try (SmbServer server = new SmbServer("test", config)) {
            assertThatThrownBy(server::open)
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("Authentication to SMB server 'test'");
        }
    }

    @Test
    void anUnknownUserIsNeverTreatedAsAGuest() {
        // Samba maps an unknown user to a guest ("map to guest = bad user"); with signing required smbj refuses it
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setUsername("nobody-here");
        try (SmbServer server = new SmbServer("test", config)) {
            assertThatThrownBy(server::open)
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining(
                            "the server gave a guest session instead of authenticating user 'nobody-here'")
                    .hasMessageContaining("guest and anonymous sessions are never accepted");
        }
    }

    @Test
    void aGuestSessionIsRefusedEvenWhenSigningIsNotRequired() {
        // smbj itself would return the guest session here: the connector checks it
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setUsername("nobody-here");
        config.setSigningRequired(false);
        try (SmbServer server = new SmbServer("test", config)) {
            assertThatThrownBy(server::open)
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining(
                            "the server gave a guest session instead of authenticating user 'nobody-here'")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain(SmbContainerSupport.PASSWORD));
        }
    }

    @Test
    void encryptDataFailsWhenTheServerCannotEncrypt() {
        SmbServerConfig config = SmbContainerSupport.noEncryption();
        config.setEncryptData(true);
        try (SmbServer server = new SmbServer("plain", config)) {
            assertThatThrownBy(server::open)
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("SMB server 'plain'")
                    .hasMessageContaining("does not support SMB 3 encryption, but encrypt-data is on");
        }
        // without the setting the same server is reachable, unencrypted
        try (SmbServer server = new SmbServer("plain", SmbContainerSupport.noEncryption());
                SmbSession session = server.open()) {
            assertThat(session.encrypted()).isFalse();
        }
    }

    @Test
    void aMissingShareIsNamed() {
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setShare("no-such-share");
        try (SmbServer server = new SmbServer("test", config)) {
            assertThatThrownBy(server::open)
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("has no share named 'no-such-share'");
        }
    }

    @Test
    void aShareThatIsNotAFileShareIsRefused() {
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setShare("IPC$");
        try (SmbServer server = new SmbServer("test", config)) {
            assertThatThrownBy(server::open)
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("is not a file share");
        }
    }

    @Test
    void anUnreachableServerFailsWithTheTarget() {
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setHost("127.0.0.1");
        config.setPort(1);
        config.setConnectTimeout(Duration.ofSeconds(2));
        try (SmbServer server = new SmbServer("down", config)) {
            assertThatThrownBy(server::open)
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("Cannot connect to SMB server 'down' (demo@127.0.0.1:1/data)");
        }
    }

    @Test
    void aClosedServerRefusesNewConnections() {
        SmbServer server = new SmbServer("test", SmbContainerSupport.demo());
        server.close();
        assertThatThrownBy(server::open).hasMessageContaining("SMB server 'test' is closed");
    }

    @Test
    void theServerHidesThePasswordAndIgnoresLaterChanges() {
        SmbServerConfig config = SmbContainerSupport.demo();
        try (SmbServer server = new SmbServer("test", config)) {
            config.setPassword("changed-afterwards");
            assertThat(server.config().getPassword()).isNull();
            assertThat(server.config().getUsername()).isEqualTo("demo");
            assertThat(server.config().toString()).doesNotContain(SmbContainerSupport.PASSWORD + "x");
            try (SmbSession session = server.open()) {
                assertThat(session.exists("/")).isTrue();
            }
        }
    }

    private static String stackText(Throwable e) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            text.append(t).append('\n');
        }
        return text.toString();
    }
}

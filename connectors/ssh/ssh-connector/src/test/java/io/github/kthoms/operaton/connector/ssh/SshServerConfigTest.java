/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Validation of the server settings: every invalid configuration stops the engine at startup. */
class SshServerConfigTest {

    private static final String FINGERPRINT = "SHA256:nFc1IDLkUNJYCtbPpd3+B5bJY7u/7b1IeVn6MSpf6aU";

    private static SshServerConfig valid() {
        SshServerConfig config = new SshServerConfig();
        config.setHost("web-01.example");
        config.setUsername("deployer");
        config.setPassword("s3cret-value");
        config.setHostKeyFingerprint(FINGERPRINT);
        return config;
    }

    private static void assertInvalid(Consumer<SshServerConfig> change, String message) {
        SshServerConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> config.validate("web", SshServerConfig.DEFAULT_STRING_VARIABLE_LIMIT))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageStartingWith("SSH server 'web': ")
                .hasMessageContaining(message)
                .hasMessageNotContaining("s3cret-value");
    }

    @Test
    void aCompleteConfigurationIsValid() {
        assertThatCode(() -> valid().validate("web", SshServerConfig.DEFAULT_STRING_VARIABLE_LIMIT))
                .doesNotThrowAnyException();
        SshServerConfig config = valid();
        assertThat(config.getPort()).isEqualTo(22);
        assertThat(config.getCommandTimeout()).isEqualTo(Duration.ofMinutes(5));
        assertThat(config.getMaxOutputBytes())
                .as("unset: the string-variable-limit applies")
                .isNull();
    }

    @Test
    void refusesMissingOrInvalidSettings() {
        assertInvalid(c -> c.setHost(" "), "host is required");
        assertInvalid(c -> c.setPort(0), "port must be between 1 and 65535, was 0");
        assertInvalid(c -> c.setPort(65536), "port must be between 1 and 65535, was 65536");
        assertInvalid(c -> c.setUsername(null), "username is required");
        assertInvalid(c -> c.setPassword(""), "set password or private-key");
        assertInvalid(c -> c.setPrivateKeyPassphrase("pass"), "private-key-passphrase requires private-key");
        assertInvalid(
                c -> c.setMaxOutputBytes(0), "max-output-bytes must be between 1 and 2000, the string-variable-limit");
        assertInvalid(
                c -> c.setMaxOutputBytes(-1), "max-output-bytes must be between 1 and 2000, the string-variable-limit");
        assertInvalid(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout must be a positive duration");
        assertInvalid(c -> c.setAuthTimeout(null), "auth-timeout must be a positive duration");
        assertInvalid(c -> c.setCommandTimeout(Duration.ofSeconds(-1)), "command-timeout must be a positive duration");
        assertInvalid(c -> c.setHeartbeatInterval(null), "heartbeat-interval must be zero");
        assertInvalid(c -> c.setHeartbeatInterval(Duration.ofSeconds(-1)), "heartbeat-interval must be zero");
        assertInvalid(c -> c.setHeartbeatMaxMissed(0), "heartbeat-max-missed must be at least 1, was 0");
    }

    @Test
    void theHeartbeatIsOnByDefaultAndZeroSwitchesItOff() {
        SshServerConfig config = valid();
        assertThat(config.getHeartbeatInterval()).isEqualTo(Duration.ofSeconds(15));
        assertThat(config.getHeartbeatMaxMissed()).isEqualTo(3);
        config.setHeartbeatInterval(Duration.ZERO);
        config.setHeartbeatMaxMissed(0); // irrelevant while the heartbeat is off
        assertThatCode(() -> config.validate("web", SshServerConfig.DEFAULT_STRING_VARIABLE_LIMIT))
                .doesNotThrowAnyException();
        assertThat(config.copy().getHeartbeatInterval()).isEqualTo(Duration.ZERO);
    }

    @Test
    void theHeartbeatIntervalIsZeroOrAtLeastOneMillisecond() {
        SshServerConfig config = valid();
        config.setHeartbeatInterval(Duration.ZERO);
        assertThatCode(() -> config.validate("web", SshServerConfig.DEFAULT_STRING_VARIABLE_LIMIT))
                .doesNotThrowAnyException();
        config.setHeartbeatInterval(Duration.ofMillis(1));
        assertThatCode(() -> config.validate("web", SshServerConfig.DEFAULT_STRING_VARIABLE_LIMIT))
                .doesNotThrowAnyException();
        assertInvalid(c -> c.setHeartbeatInterval(Duration.ofNanos(999_000)), "heartbeat-interval must be zero");
    }

    @Test
    void theOutputCapDefaultsToTheStringVariableLimitOf2000AndCannotExceedIt() {
        // stdout and stderr become string variables: NVARCHAR2(2000) on Oracle, varchar(4000) elsewhere;
        // a larger cap would let the flush fail after the command ran, and a job retry would run it again
        try (SshServer server = new SshServer("web", valid())) {
            assertThat(server.settings().stringVariableLimit()).isEqualTo(2000);
            assertThat(server.settings().maxOutputBytes()).isEqualTo(2000);
        }
        assertInvalid(
                c -> c.setMaxOutputBytes(2001),
                "max-output-bytes must be between 1 and 2000, the string-variable-limit, was 2001. stdout and "
                        + "stderr become string variables, which Operaton stores in at most 2000 characters on Oracle");
        SshServerConfig atTheDefault = valid();
        atTheDefault.setMaxOutputBytes(2000);
        assertThatCode(() -> new SshServer("web", atTheDefault).close()).doesNotThrowAnyException();
    }

    @Test
    void aRaisedStringVariableLimitAllowsUpTo4000() {
        SshServerConfig raised = valid();
        raised.setMaxOutputBytes(4000);
        try (SshServer server = new SshServer("web", raised, 4000)) {
            assertThat(server.settings().maxOutputBytes()).isEqualTo(4000);
            assertThat(server.settings().stringVariableLimit()).isEqualTo(4000);
        }
        try (SshServer server = new SshServer("web", valid(), 4000)) {
            assertThat(server.settings().maxOutputBytes())
                    .as("the default follows the limit")
                    .isEqualTo(4000);
        }
        SshServerConfig tooLarge = valid();
        tooLarge.setMaxOutputBytes(4001);
        assertThatThrownBy(() -> new SshServer("web", tooLarge, 4000))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageStartingWith("SSH server 'web': max-output-bytes must be between 1 and 4000");
        for (int invalid : new int[] {0, 4001}) {
            assertThatThrownBy(() -> new SshServer("web", valid(), invalid))
                    .isInstanceOf(SshConnectorException.class)
                    .hasMessageStartingWith("string-variable-limit must be between 1 and 4000, was " + invalid);
            assertThatThrownBy(() -> new SshServerRegistry(Map.of("web", valid()), null, invalid))
                    .isInstanceOf(SshConnectorException.class)
                    .hasMessageStartingWith("string-variable-limit must be between 1 and 4000");
        }
    }

    @Test
    void hostKeyVerificationIsMandatory() {
        assertInvalid(c -> c.setHostKeyFingerprint(null), "host key verification is mandatory");
        assertInvalid(c -> c.setKnownHosts("/etc/ssh/ssh_known_hosts"), "mutually exclusive");
        assertInvalid(c -> c.setHostKeyFingerprint("SHA256:short"), "host-key-fingerprint must look like");
        assertInvalid(
                c -> {
                    c.setHostKeyFingerprint(null);
                    c.setKnownHosts("/does/not/exist/known_hosts");
                },
                "known-hosts file '/does/not/exist/known_hosts' does not exist or is not readable");
    }

    @Test
    void acceptsAnMd5Fingerprint() {
        SshServerConfig config = valid();
        config.setHostKeyFingerprint("MD5:7b:a9:3a:4c:66:42:1f:52:0e:35:bd:2a:3c:07:4a:1b");
        assertThatCode(() -> config.validate("web", SshServerConfig.DEFAULT_STRING_VARIABLE_LIMIT))
                .doesNotThrowAnyException();
    }

    @Test
    void anUnreadablePrivateKeyStopsTheServer() {
        SshServerConfig config = valid();
        config.setPrivateKey("/does/not/exist/id_ed25519");
        assertThatThrownBy(() -> new SshServer("web", config))
                .isInstanceOf(SshConnectorException.class)
                .hasMessage("SSH server 'web': private-key is neither PEM text (starting with -----BEGIN) nor the "
                        + "path of a readable key file (NoSuchFileException); the value is not shown because it may "
                        + "be key material")
                .hasNoCause();

        config.setPrivateKey("-----BEGIN OPENSSH PRIVATE KEY-----\nbm90IGEga2V5\n-----END OPENSSH PRIVATE KEY-----\n");
        assertThatThrownBy(() -> new SshServer("web", config))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageContaining("cannot load the private key")
                .hasMessageNotContaining("bm90IGEga2V5")
                .hasNoCause();
    }

    /** Every message of the exception, its causes and suppressed exceptions, and the stack trace text. */
    private static String everything(Throwable e) {
        java.io.StringWriter text = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(text));
        return text.toString();
    }

    @Test
    void aPrivateKeyWithoutItsPemHeaderIsNeverEchoed() {
        // the body of an OpenSSH key pasted without its -----BEGIN line, multi-line and single-line
        String body = "b3BlbnNzaC1rZXktdjEAAAAABG5vbmUAAAAEbm9uZQAAAAAAAAABAAAAMwAAAAtzc2gtZW\n"
                + "QyNTUxOQAAACBzZWNyZXQta2V5LW1hdGVyaWFsLXRoYXQtbXVzdC1ub3QtbGVhaw==\n";
        for (String value : new String[] {body, body.replace("\n", ""), "PuTTY-User-Key-File-3: ssh-ed25519\nAAAA"}) {
            SshServerConfig config = valid();
            config.setPrivateKey(value);

            assertThatThrownBy(() -> new SshServer("web", config))
                    .isInstanceOf(SshConnectorException.class)
                    .hasMessageContaining("private-key is neither PEM text (starting with -----BEGIN) nor the path")
                    .satisfies(e -> {
                        String all = everything(e);
                        for (String line : value.strip().split("\n")) {
                            assertThat(all).doesNotContain(line.strip());
                        }
                        assertThat(all).doesNotContain("AAAAMwAAAAtzc2gtZW");
                    });
        }
    }

    @Test
    void anInvalidOrUnreadableKeyPathFailsAsAConnectorErrorNamingTheServer() throws Exception {
        java.nio.file.Path directory = java.nio.file.Files.createTempDirectory("not-a-key");
        directory.toFile().deleteOnExit();
        for (String value : new String[] {"file:/tmp/a\0b", "/tmp/a\0b", "file:" + directory, directory.toString()}) {
            SshServerConfig config = valid();
            config.setPrivateKey(value);

            assertThatThrownBy(() -> new SshServer("web", config))
                    .isExactlyInstanceOf(SshConnectorException.class)
                    .hasMessageStartingWith("SSH server 'web': private-key is neither PEM text")
                    .hasNoCause()
                    .satisfies(e -> assertThat(everything(e)).doesNotContain(value));
        }
    }

    @Test
    void aPemKeyThatTheParserRejectsWithAnIllegalArgumentIsAConnectorError() {
        SshServerConfig config = valid();
        config.setPrivateKey("-----BEGIN OPENSSH PRIVATE KEY-----\n!!secret*material*not*base64!!\n"
                + "-----END OPENSSH PRIVATE KEY-----\n");

        assertThatThrownBy(() -> new SshServer("web", config))
                .isExactlyInstanceOf(SshConnectorException.class)
                .hasMessageStartingWith("SSH server 'web': cannot load the private key")
                .hasNoCause()
                .satisfies(e -> assertThat(everything(e)).doesNotContain("secret*material"));
    }

    @Test
    void anInvalidKnownHostsPathFailsAsAConnectorError() {
        assertInvalid(
                c -> {
                    c.setHostKeyFingerprint(null);
                    c.setKnownHosts("/tmp/known\0hosts");
                },
                "does not exist or is not readable");
    }

    @Test
    void pemTextAfterAByteOrderMarkIsReadAsPem() {
        SshServerConfig config = valid();
        config.setPrivateKey(
                "\uFEFF-----BEGIN OPENSSH PRIVATE KEY-----\nbm90IGEga2V5\n-----END OPENSSH PRIVATE KEY-----\n");

        assertThatThrownBy(() -> new SshServer("web", config))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageContaining("cannot load the private key")
                .hasMessageNotContaining("bm90IGEga2V5")
                .hasNoCause();
    }

    @Test
    void theSettingsOfAServerShowNoSecretAndNoMutableConfiguration() {
        try (SshServer server = new SshServer("web", valid())) {
            SshServerSettings settings = server.settings();

            assertThat(settings.host()).isEqualTo("web-01.example");
            assertThat(settings.username()).isEqualTo("deployer");
            assertThat(settings.passwordAuthentication()).isTrue();
            assertThat(settings.publicKeyAuthentication()).isFalse();
            assertThat(settings.hostKeyFingerprint()).isEqualTo(FINGERPRINT);
            assertThat(settings.toString()).doesNotContain("s3cret-value");
        }
        assertThat(java.util.Arrays.stream(SshServerSettings.class.getRecordComponents())
                        .map(java.lang.reflect.RecordComponent::getName))
                .doesNotContain("password", "privateKey", "privateKeyPassphrase");
        assertThat(java.util.Arrays.stream(SshServer.class.getMethods()).map(java.lang.reflect.Method::getReturnType))
                .as("no public method of SshServer hands out the configuration with its secrets")
                .doesNotContain(SshServerConfig.class);
    }

    @Test
    void toStringHidesTheSecrets() {
        SshServerConfig config = valid();
        config.setPrivateKey(
                "-----BEGIN OPENSSH PRIVATE KEY-----\nAAAA-key-material\n-----END OPENSSH PRIVATE KEY-----");
        config.setPrivateKeyPassphrase("passphrase-value");

        assertThat(config.toString())
                .contains("host=web-01.example", "username=deployer", "auth=key+password", "hostKeyCheck=fingerprint")
                .doesNotContain("s3cret-value", "key-material", "passphrase-value");
    }

    @Test
    void theRegistryResolvesNamedAndDefaultServers() {
        SshServerConfig other = valid();
        other.setHost("web-02.example");
        try (SshServerRegistry registry = new SshServerRegistry(Map.of("web-01", valid(), "web-02", other), "web-02")) {
            assertThat(registry.server(null).name()).isEqualTo("web-02");
            assertThat(registry.server("web-01").settings().host()).isEqualTo("web-01.example");
            assertThatThrownBy(() -> registry.server("db"))
                    .isInstanceOf(SshConnectorException.class)
                    .hasMessageContaining("Unknown SSH server 'db'");
        }
        try (SshServerRegistry registry = new SshServerRegistry(Map.of("only", valid()), null)) {
            assertThat(registry.server(" ").name()).isEqualTo("only");
        }
        SshServerConfig second = valid();
        try (SshServerRegistry registry = new SshServerRegistry(Map.of("a", valid(), "b", second), null)) {
            assertThatThrownBy(() -> registry.server(null)).hasMessageContaining("no default server configured");
        }
        assertThatThrownBy(() -> new SshServerRegistry(Map.of(), null))
                .hasMessageContaining("No SSH server configured");
        assertThatThrownBy(() -> new SshServerRegistry(Map.of("a", valid()), "b"))
                .hasMessageContaining("The default SSH server 'b' is not configured");
    }
}

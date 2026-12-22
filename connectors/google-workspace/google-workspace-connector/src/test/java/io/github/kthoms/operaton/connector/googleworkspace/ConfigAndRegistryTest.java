/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigAndRegistryTest {

    private static GoogleAccountConfig valid() {
        return Fixture.account("http://localhost:1");
    }

    private static void rejects(Consumer<GoogleAccountConfig> change, String message) {
        GoogleAccountConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> new GoogleWorkspaceRegistry(Map.of("a", config), null))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("Google account 'a': ")
                .hasMessageContaining(message);
    }

    @Test
    void maxCallDurationIsBoundedByTheRequestTimeoutAndOneHour() {
        rejects(c -> c.setMaxCallDuration(null), "max-call-duration must be at least request-timeout");
        rejects(
                c -> {
                    c.setRequestTimeout(Duration.ofSeconds(20));
                    c.setMaxCallDuration(Duration.ofSeconds(19));
                },
                "max-call-duration must be at least request-timeout");
        rejects(c -> c.setMaxCallDuration(Duration.ofHours(2)), "max-call-duration must not exceed PT1H");
        GoogleAccountConfig boundary = valid();
        boundary.setRequestTimeout(Duration.ofSeconds(20));
        boundary.setMaxCallDuration(Duration.ofSeconds(20));
        new GoogleWorkspaceRegistry(Map.of("a", boundary), null);
        boundary.setMaxCallDuration(Duration.ofHours(1));
        new GoogleWorkspaceRegistry(Map.of("a", boundary), null);
        assertThat(new GoogleAccountConfig().getMaxCallDuration()).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void validatesEveryLimitAndSetting() {
        rejects(c -> c.setServiceAccountKeyPath("/some/file"), "exactly one of service-account-key-path");
        rejects(c -> c.setServiceAccountKeyJson(null), "exactly one of service-account-key-path");
        rejects(c -> c.setScopes(List.of()), "scopes must name at least one");
        rejects(c -> c.setSheetsBaseUrl("ftp://x"), "sheets-base-url is not a valid absolute http or https URL");
        rejects(c -> c.setDriveBaseUrl(" "), "drive-base-url must not be blank");
        rejects(c -> c.setGmailBaseUrl("not a url"), "gmail-base-url is not a valid");
        rejects(c -> c.setTokenUri("nope"), "token-uri is not a valid");
        rejects(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout must be a positive duration");
        rejects(c -> c.setRequestTimeout(Duration.ofSeconds(-1)), "request-timeout must be a positive duration");
        rejects(c -> c.setMaxRetries(11), "max-retries must be between 0 and 10");
        rejects(c -> c.setMaxRetries(-1), "max-retries must be between 0 and 10");
        rejects(c -> c.setRetryDelay(Duration.ZERO), "retry-delay must be a positive duration");
        rejects(c -> c.setMaxRetryWait(Duration.ZERO), "max-retry-wait must be a positive duration");
        rejects(c -> c.setMaxUploadSize(0), "max-upload-size and max-download-size must be positive");
        rejects(c -> c.setMaxDownloadSize(-5), "max-upload-size and max-download-size must be positive");
        rejects(
                c -> {
                    c.setTrustStore("/a");
                    c.setCaCertificate("/b");
                },
                "either trust-store or ca-certificate");
    }

    @Test
    void readsTheKeyFromAFileAndFailsAtStartupForBadOnes(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("sa.json");
        Files.writeString(file, Fixture.keyJson("http://localhost:1/token"));
        GoogleAccountConfig fromFile = valid();
        fromFile.setServiceAccountKeyJson(null);
        fromFile.setServiceAccountKeyPath(file.toString());

        assertThat(new GoogleWorkspaceRegistry(Map.of("a", fromFile), null).names())
                .containsExactly("a");

        fromFile.setServiceAccountKeyPath(dir.resolve("missing.json").toString());
        assertThatThrownBy(() -> new GoogleWorkspaceRegistry(Map.of("a", fromFile), null))
                .hasMessageContaining("Google account 'a': the service account key file")
                .hasMessageContaining("does not exist");
        Files.writeString(file, "{\"client_email\":\"x@y\",\"private_key\":\"LEAKME\"}");
        fromFile.setServiceAccountKeyPath(file.toString());
        assertThatThrownBy(() -> new GoogleWorkspaceRegistry(Map.of("a", fromFile), null))
                .hasMessageContaining("Google account 'a': The service account key's 'private_key' is not a PKCS#8 PEM")
                .hasMessageNotContaining("LEAKME");
    }

    @Test
    void resolvesAccountsByNameDefaultAndSingleton() {
        Map<String, GoogleAccountConfig> two = new LinkedHashMap<>();
        two.put("a", valid());
        two.put("b", valid());

        GoogleWorkspaceRegistry registry = new GoogleWorkspaceRegistry(two, "b");
        assertThat(registry.account(null).name()).isEqualTo("b");
        assertThat(registry.account("a").name()).isEqualTo("a");
        assertThat(new GoogleWorkspaceRegistry(Map.of("only", valid()), null)
                        .account(" ")
                        .name())
                .isEqualTo("only");
        assertThatThrownBy(() -> new GoogleWorkspaceRegistry(two, null).account(null))
                .hasMessageContaining("No 'account' given and no default Google account configured");
        assertThatThrownBy(() -> registry.account("zzz"))
                .hasMessageContaining("Unknown Google account (parameter 'account'); configured: [a, b]")
                .hasMessageNotContaining("zzz");
        assertThatThrownBy(() -> new GoogleWorkspaceRegistry(two, "zzz"))
                .hasMessageContaining("The default Google account 'zzz' is not configured");
        assertThatThrownBy(() -> new GoogleWorkspaceRegistry(Map.of(), null))
                .hasMessageContaining("No Google account configured");
        registry.close();
        assertThatThrownBy(() -> registry.account("a")).hasMessageContaining("registry is closed");
    }

    @Test
    void toStringShowsNoKeyMaterial() {
        assertThat(valid().toString())
                .contains("inline:***")
                .doesNotContain("BEGIN")
                .doesNotContain(Fixture.CLIENT_EMAIL);
    }

    @Test
    void currentFailsOutsideACommand() {
        assertThatThrownBy(GoogleWorkspaceRegistry::current)
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("must run inside a process engine command");
    }

    @Test
    void aLimitSetOnThePluginThatDiffersFromTheGivenRegistryStopsTheEngine() {
        GoogleWorkspaceRegistry registryA = new GoogleWorkspaceRegistry(Map.of("a", valid()), null);
        GoogleWorkspacePlugin pluginA = new GoogleWorkspacePlugin(registryA);
        pluginA.setStringVariableLimit(4000);

        assertThatThrownBy(() -> pluginA.preInit(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("string-variable-limit 4000 was set on the plugin")
                .hasMessageContaining("a ready registry with string-variable-limit 2000");

        GoogleWorkspaceRegistry registryB = new GoogleWorkspaceRegistry(Map.of("a", valid()), null, 4000);
        GoogleWorkspacePlugin pluginB = new GoogleWorkspacePlugin(registryB);
        pluginB.setStringVariableLimit(4000);
        pluginB.preInit(null);
        assertThat(pluginB.getRegistry()).isSameAs(registryB);

        GoogleWorkspacePlugin pluginC = new GoogleWorkspacePlugin(registryA);
        pluginC.preInit(null);
        assertThat(pluginC.getRegistry().stringVariableLimit()).isEqualTo(2000);
    }
}

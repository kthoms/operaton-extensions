/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Startup validation: an invalid configuration stops the engine with a message that names the property and never a value. */
class GitRepositoriesTest {

    private static final String SECRET = "SECRET-VALUE-d34db33f";

    @TempDir
    Path tmp;

    private GitRepositoryConfig https(Consumer<GitRepositoryConfig> tweak) {
        GitRepositoryConfig config = new GitRepositoryConfig();
        config.setUrl("https://git.example/ops/releases.git");
        tweak.accept(config);
        return config;
    }

    private GitRepositories create(Map<String, GitRepositoryConfig> configs) {
        return new GitRepositories(configs, null, tmp.resolve("ws"), 5, Duration.ofHours(1), 2000);
    }

    private void assertRejected(Consumer<GitRepositoryConfig> tweak, String property) {
        assertThatThrownBy(() -> create(Map.of("r", https(tweak))).close())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("repository 'r'")
                .hasMessageContaining(property)
                .satisfies(
                        e -> assertThat(e.getMessage()).doesNotContain(SECRET).doesNotContain("git.example"));
    }

    private void assertAccepted(Consumer<GitRepositoryConfig> tweak) {
        create(Map.of("r", https(tweak))).close();
    }

    @Test
    void anEngineWithoutRepositoriesDoesNotStart() {
        assertThatThrownBy(() -> create(Map.of())).hasMessageContaining("at least one Git repository");
        assertThatThrownBy(() -> create(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void everyLimitAcceptsItsBoundsAndRefusesOneBeyond() {
        assertAccepted(c -> c.setTimeout(Duration.ofSeconds(1)));
        assertRejected(c -> c.setTimeout(Duration.ofMillis(999)), "timeout");
        assertAccepted(c -> {
            c.setTimeout(Duration.ofMinutes(10));
            c.setOperationTimeout(Duration.ofMinutes(10));
        });
        assertRejected(c -> c.setTimeout(Duration.ofMinutes(10).plusSeconds(1)), "timeout");
        assertAccepted(c -> c.setOperationTimeout(Duration.ofHours(1)));
        assertRejected(c -> c.setOperationTimeout(Duration.ofHours(1).plusSeconds(1)), "operation-timeout");
        assertRejected(c -> c.setOperationTimeout(Duration.ofSeconds(29)), "operation-timeout");

        assertAccepted(c -> c.setMaxCloneDepth(GitRepositoryConfig.LIMIT_MAX_CLONE_DEPTH));
        assertRejected(c -> c.setMaxCloneDepth(GitRepositoryConfig.LIMIT_MAX_CLONE_DEPTH + 1), "max-clone-depth");
        assertRejected(c -> c.setMaxCloneDepth(0), "max-clone-depth");
        assertAccepted(c -> c.setCloneDepth(GitRepositoryConfig.DEFAULT_MAX_CLONE_DEPTH));
        assertRejected(c -> c.setCloneDepth(GitRepositoryConfig.DEFAULT_MAX_CLONE_DEPTH + 1), "clone-depth");
        assertRejected(c -> c.setCloneDepth(0), "clone-depth");

        assertAccepted(c -> c.setMaxCloneBytes(GitRepositoryConfig.MIN_MAX_CLONE_BYTES));
        assertRejected(c -> c.setMaxCloneBytes(GitRepositoryConfig.MIN_MAX_CLONE_BYTES - 1), "max-clone-bytes");
        assertAccepted(c -> c.setMaxCloneBytes(GitRepositoryConfig.LIMIT_MAX_CLONE_BYTES));
        assertRejected(c -> c.setMaxCloneBytes(GitRepositoryConfig.LIMIT_MAX_CLONE_BYTES + 1), "max-clone-bytes");

        assertAccepted(c -> c.setMaxFiles(1));
        assertRejected(c -> c.setMaxFiles(0), "max-files");
        assertAccepted(c -> c.setMaxFiles(GitRepositoryConfig.LIMIT_MAX_FILES));
        assertRejected(c -> c.setMaxFiles(GitRepositoryConfig.LIMIT_MAX_FILES + 1), "max-files");

        assertAccepted(c -> c.setMaxFileBytes(1));
        assertRejected(c -> c.setMaxFileBytes(0), "max-file-bytes");
        assertAccepted(c -> c.setMaxFileBytes(GitRepositoryConfig.LIMIT_MAX_FILE_BYTES));
        assertRejected(c -> c.setMaxFileBytes(GitRepositoryConfig.LIMIT_MAX_FILE_BYTES + 1), "max-file-bytes");

        assertAccepted(c -> c.setMaxLogEntries(1));
        assertRejected(c -> c.setMaxLogEntries(0), "max-log-entries");
        assertAccepted(c -> c.setMaxLogEntries(GitRepositoryConfig.LIMIT_MAX_LOG_ENTRIES));
        assertRejected(c -> c.setMaxLogEntries(GitRepositoryConfig.LIMIT_MAX_LOG_ENTRIES + 1), "max-log-entries");

        assertAccepted(c -> c.setMaxMessageLength(1));
        assertRejected(c -> c.setMaxMessageLength(0), "max-message-length");
        assertAccepted(c -> c.setMaxMessageLength(GitRepositoryConfig.LIMIT_MAX_MESSAGE_LENGTH));
        assertRejected(
                c -> c.setMaxMessageLength(GitRepositoryConfig.LIMIT_MAX_MESSAGE_LENGTH + 1), "max-message-length");
    }

    @Test
    void registryLimitsAreBounded() {
        GitRepositoryConfig config = https(c -> {});
        assertThatThrownBy(() ->
                        new GitRepositories(Map.of("r", config), null, tmp.resolve("a"), 0, Duration.ofHours(1), 2000))
                .hasMessageContaining("max-workspaces");
        assertThatThrownBy(() -> new GitRepositories(
                        Map.of("r", config), null, tmp.resolve("b"), 1001, Duration.ofHours(1), 2000))
                .hasMessageContaining("max-workspaces");
        new GitRepositories(Map.of("r", config), null, tmp.resolve("c"), 1000, Duration.ofMinutes(1), 4000).close();
        new GitRepositories(Map.of("r", config), null, tmp.resolve("d"), 1, Duration.ofMinutes(1), 1).close();
        assertThatThrownBy(() -> new GitRepositories(
                        Map.of("r", config), null, tmp.resolve("e"), 5, Duration.ofSeconds(59), 2000))
                .hasMessageContaining("workspace-max-age");
        assertThatThrownBy(() ->
                        new GitRepositories(Map.of("r", config), null, tmp.resolve("f"), 5, Duration.ofHours(1), 4001))
                .hasMessageContaining("string-variable-limit");
        assertThatThrownBy(() ->
                        new GitRepositories(Map.of("r", config), null, tmp.resolve("g"), 5, Duration.ofHours(1), 0))
                .hasMessageContaining("string-variable-limit");
    }

    @Test
    void theRemoteMustBeAnAllowedUrl() {
        assertRejected(c -> c.setUrl("http://git.example/x.git"), "url");
        assertRejected(c -> c.setUrl("file:///srv/git/x.git"), "url");
        assertRejected(c -> c.setUrl("/srv/git/x.git"), "url");
        assertRejected(c -> c.setUrl("ext::sh -c id"), "url");
        assertRejected(c -> c.setUrl("https://user:" + SECRET + "@git.example/x.git"), "url");
        assertRejected(c -> c.setUrl(null), "url");
        assertAccepted(c -> {
            c.setUrl("file:///srv/git/x.git");
            c.setAllowLocalRemote(true);
        });
    }

    @Test
    void credentialsMustFitTheTransport() {
        assertRejected(c -> c.setSshPrivateKey(SECRET), "ssh-private-key");
        assertRejected(c -> c.setKnownHosts("/etc/known_hosts"), "known-hosts");
        assertRejected(c -> c.setHostKeyFingerprint("SHA256:" + "A".repeat(43)), "host-key-fingerprint");
        assertRejected(
                c -> {
                    c.setUrl("ssh://git@git.example/x.git");
                    c.setToken(SECRET);
                },
                "token");
        assertRejected(
                c -> {
                    c.setToken(SECRET);
                    c.setUsername(null);
                },
                "username");
        assertRejected(c -> c.setToken("has space " + SECRET), "token");
        assertRejected(c -> c.setSshPrivateKeyPassphrase(SECRET), "ssh-private-key-passphrase");
    }

    @Test
    void anSshRemoteNeedsAKeyAndExactlyOneTrustAnchor() {
        Consumer<GitRepositoryConfig> ssh = c -> c.setUrl("ssh://git@git.example/x.git");
        assertRejected(ssh, "ssh-private-key");
        assertRejected(ssh.andThen(c -> c.setSshPrivateKey("-----BEGIN PRIVATE KEY-----\n" + SECRET)), "known-hosts");
        assertRejected(
                ssh.andThen(c -> {
                    c.setSshPrivateKey("-----BEGIN PRIVATE KEY-----\n" + SECRET);
                    c.setKnownHosts("/etc/known_hosts");
                    c.setHostKeyFingerprint("SHA256:" + "A".repeat(43));
                }),
                "mutually exclusive");
        assertRejected(
                ssh.andThen(c -> {
                    c.setSshPrivateKey("-----BEGIN PRIVATE KEY-----\n" + SECRET);
                    c.setHostKeyFingerprint("MD5:aa:bb");
                }),
                "host-key-fingerprint");
        assertRejected(
                ssh.andThen(c -> {
                    c.setSshPrivateKey("-----BEGIN PRIVATE KEY-----\n" + SECRET);
                    c.setHostKeyFingerprint("SHA256:" + "A".repeat(43));
                }),
                "ssh-private-key");
        assertRejected(
                ssh.andThen(c -> {
                    c.setSshPrivateKey("/does/not/exist/" + SECRET);
                    c.setHostKeyFingerprint("SHA256:" + "A".repeat(43));
                }),
                "ssh-private-key");
    }

    @Test
    void theAuthorIdentityIsAPairWithoutControlCharactersOrBrackets() {
        assertRejected(c -> c.setAuthorName("Bot"), "author-name");
        assertRejected(c -> c.setAuthorEmail("bot@example.com"), "author-name");
        assertRejected(
                c -> {
                    c.setAuthorName("Bot <x>");
                    c.setAuthorEmail("bot@example.com");
                },
                "author-name");
        assertRejected(
                c -> {
                    c.setAuthorName("Bot");
                    c.setAuthorEmail("not-an-email");
                },
                "author-email");
        assertAccepted(c -> {
            c.setAuthorName("Release Bot");
            c.setAuthorEmail("release-bot@example.com");
        });
    }

    @Test
    void repositoryNamesAreRestricted() {
        for (String name : new String[] {"", "-a", "a b", "a/b", "x".repeat(65), ".hidden"}) {
            assertThatThrownBy(() -> create(Map.of(name, https(c -> {}))))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("repository name");
        }
        create(Map.of("x".repeat(64), https(c -> {}))).close();
    }

    @Test
    void theDefaultRepositoryIsResolvedAsDocumented() {
        Map<String, GitRepositoryConfig> two = new LinkedHashMap<>();
        two.put("a", https(c -> {}));
        two.put("b", https(c -> {}));
        try (GitRepositories none = create(two)) {
            assertThatThrownBy(() -> none.repository(null)).hasMessageContaining("parameter 'repository' is required");
            assertThat(none.repository("b").name()).isEqualTo("b");
            assertThatThrownBy(() -> none.repository("c")).hasMessageContaining("not configured");
        }
        try (GitRepositories named = new GitRepositories(two, "b", tmp.resolve("n"), 5, Duration.ofHours(1), 2000)) {
            assertThat(named.repository(null).name()).isEqualTo("b");
        }
        assertThatThrownBy(() -> new GitRepositories(two, "zzz", tmp.resolve("m"), 5, Duration.ofHours(1), 2000))
                .hasMessageContaining("default-repository");
        try (GitRepositories single = create(Map.of("only", https(c -> {})))) {
            assertThat(single.repository(null).name()).isEqualTo("only");
        }
    }

    @Test
    void secretsAreNeverPartOfAnyToStringOrSettings() {
        GitRepositoryConfig config = https(c -> {
            c.setToken(SECRET);
            c.setSshPrivateKeyPassphrase(null);
        });
        try (GitRepositories registry = create(Map.of("r", config))) {
            assertThat(config.toString()).doesNotContain(SECRET).doesNotContain("git.example");
            assertThat(registry.repository("r").toString())
                    .doesNotContain(SECRET)
                    .doesNotContain("git.example");
            assertThat(registry.repository("r").settings().toString())
                    .doesNotContain(SECRET)
                    .doesNotContain("git.example");
            assertThat(registry.repository("r").settings().tokenAuthentication())
                    .isTrue();
        }
    }

    @Test
    void aSubclassThatOverridesAGetterIsHonouredAndLaterChangesHaveNoEffect() {
        GitRepositoryConfig vault = new GitRepositoryConfig() {
            @Override
            public String getToken() {
                return "from-the-vault";
            }
        };
        vault.setUrl("https://git.example/ops/releases.git");
        try (GitRepositories registry = create(Map.of("r", vault))) {
            assertThat(registry.repository("r").settings().tokenAuthentication())
                    .isTrue();
            assertThat(registry.repository("r").credentials()).isNotNull();
            vault.setUrl("http://changed.example/x.git");
            assertThat(registry.repository("r").remoteUrl()).isEqualTo("https://git.example/ops/releases.git");
        }
    }

    @Test
    void closeIsIdempotent() {
        GitRepositories registry = create(Map.of("r", https(c -> {})));
        registry.close();
        registry.close();
    }
}

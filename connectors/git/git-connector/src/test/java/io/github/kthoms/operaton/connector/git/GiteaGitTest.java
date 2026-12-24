/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import static io.github.kthoms.operaton.connector.git.GitTestSupport.AUTHOR_EMAIL;
import static io.github.kthoms.operaton.connector.git.GitTestSupport.AUTHOR_NAME;
import static io.github.kthoms.operaton.connector.git.GitTestSupport.cloneWorkspace;
import static io.github.kthoms.operaton.connector.git.GitTestSupport.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.git.internal.GitOperation;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** HTTPS-style token and SSH key authentication against a real Git server (Gitea in a container). */
class GiteaGitTest {

    private static GiteaSupport gitea;

    @TempDir
    java.nio.file.Path tmp;

    @BeforeAll
    static void container() {
        gitea = GiteaSupport.get();
    }

    private GitRepositories registry(Consumer<GitRepositoryConfig> tweak) {
        GitRepositoryConfig config = new GitRepositoryConfig();
        config.setAuthorName(AUTHOR_NAME);
        config.setAuthorEmail(AUTHOR_EMAIL);
        config.setTimeout(Duration.ofSeconds(20));
        tweak.accept(config);
        return new GitRepositories(Map.of("r", config), null, tmp.resolve("ws"), 5, Duration.ofHours(1), 2000);
    }

    private static void http(GitRepositoryConfig c) {
        c.setUrl(gitea.httpUrl());
        c.setUsername(GiteaSupport.OWNER);
        c.setToken(gitea.token());
    }

    private static void ssh(GitRepositoryConfig c) {
        c.setUrl(gitea.sshUrl());
        c.setSshPrivateKey(gitea.sshPrivateKeyPem());
        c.setHostKeyFingerprint(gitea.hostKeyFingerprints());
    }

    @Test
    void aTokenClonesCommitsTagsAndPushesAndTheServerHoldsTheResult() throws Exception {
        String tag = "v-http-" + System.nanoTime();
        String content = "image:\n  tag: " + tag + "\n";
        try (GitRepositories registry = registry(GiteaGitTest::http)) {
            String workspace = cloneWorkspace(registry);
            run(
                    registry,
                    GitOperation.WRITE_FILE,
                    "workspace",
                    workspace,
                    "path",
                    "deploy/values.yaml",
                    "content",
                    content,
                    "commitMessage",
                    "Bump to " + tag);
            run(registry, GitOperation.TAG, "workspace", workspace, "name", tag, "message", "Release " + tag);
            Map<String, Object> pushed =
                    run(registry, GitOperation.PUSH, "workspace", workspace, "branch", "main", "tag", tag);

            assertThat(pushed.get("commitId")).isEqualTo(gitea.headOfMain());
            assertThat(gitea.fileOnMain("deploy/values.yaml")).isEqualTo(content);
            assertThat(gitea.hasTag(tag)).isTrue();
            assertThat(run(registry, GitOperation.PUSH, "workspace", workspace, "branch", "main"))
                    .containsEntry("upToDate", true);
            run(registry, GitOperation.CLEANUP, "workspace", workspace);
        }
    }

    @Test
    void aWrongTokenFailsWithAMessageThatNamesNeitherTheTokenNorTheUrl() {
        try (GitRepositories registry = registry(c -> {
            http(c);
            c.setToken("0123456789abcdef0123456789abcdef01234567");
        })) {
            // the repository is public, so a clone needs no credential; a push does
            String workspace = cloneWorkspace(registry);
            run(
                    registry,
                    GitOperation.WRITE_FILE,
                    "workspace",
                    workspace,
                    "path",
                    "denied.txt",
                    "content",
                    "1",
                    "commitMessage",
                    "Denied");
            Throwable failure = failure(() -> run(registry, GitOperation.PUSH, "workspace", workspace));
            assertThat(failure).isInstanceOf(GitConnectorException.class).hasMessageContaining("authentication failed");
            assertThat(failure.getMessage())
                    .doesNotContain("0123456789abcdef")
                    .doesNotContain(gitea.httpUrl())
                    .doesNotContain("127.0.0.1");
        }
    }

    @Test
    void anSshKeyClonesCommitsAndPushesWithTheHostKeyPinned() throws Exception {
        String name = "ssh-" + System.nanoTime() + ".txt";
        try (GitRepositories registry = registry(GiteaGitTest::ssh)) {
            String workspace = cloneWorkspace(registry);
            run(
                    registry,
                    GitOperation.WRITE_FILE,
                    "workspace",
                    workspace,
                    "path",
                    name,
                    "content",
                    "via ssh",
                    "commitMessage",
                    "Add " + name);
            Map<String, Object> pushed = run(registry, GitOperation.PUSH, "workspace", workspace);
            assertThat(pushed.get("commitId")).isEqualTo(gitea.headOfMain());
            assertThat(gitea.fileOnMain(name)).isEqualTo("via ssh");
        }
    }

    @Test
    void aKnownHostsFileWorksAsTheTrustAnchorToo() throws Exception {
        java.nio.file.Path knownHosts = gitea.knownHostsFile(tmp);
        try (GitRepositories registry = registry(c -> {
            c.setUrl(gitea.sshUrl());
            c.setSshPrivateKey(gitea.sshPrivateKeyPem());
            c.setKnownHosts(knownHosts.toString());
        })) {
            assertThat(run(registry, GitOperation.CLONE)).containsKey("commitId");
        }
    }

    @Test
    void aHashedKnownHostsEntryWorksAndARevokedKeyIsRefused() throws Exception {
        java.nio.file.Path plain = gitea.knownHostsFile(tmp);
        java.nio.file.Path hashed = tmp.resolve("known_hosts_hashed");
        java.nio.file.Files.copy(plain, hashed);
        Process hash = new ProcessBuilder("ssh-keygen", "-H", "-f", hashed.toString())
                .redirectErrorStream(true)
                .start();
        String output = new String(hash.getInputStream().readAllBytes());
        assertThat(hash.waitFor()).as(output).isZero();
        assertThat(java.nio.file.Files.readString(hashed)).startsWith("|1|");
        try (GitRepositories registry = registry(c -> {
            c.setUrl(gitea.sshUrl());
            c.setSshPrivateKey(gitea.sshPrivateKeyPem());
            c.setKnownHosts(hashed.toString());
        })) {
            assertThat(run(registry, GitOperation.CLONE)).containsKey("commitId");
        }

        java.nio.file.Path revoked = tmp.resolve("known_hosts_revoked");
        StringBuilder lines = new StringBuilder();
        for (String line : java.nio.file.Files.readString(plain).split("\n")) {
            if (!line.isBlank()) {
                lines.append("@revoked ").append(line).append('\n');
            }
        }
        java.nio.file.Files.writeString(revoked, lines.toString());
        try (GitRepositories registry = registry(c -> {
            c.setUrl(gitea.sshUrl());
            c.setSshPrivateKey(gitea.sshPrivateKeyPem());
            c.setKnownHosts(revoked.toString());
        })) {
            assertThat(failure(() -> run(registry, GitOperation.CLONE)))
                    .hasMessageContaining("host key was not accepted");
        }
    }

    @Test
    void aHostKeyThatIsNotPinnedRefusesTheConnectionBeforeAnyCredentialIsSent() {
        try (GitRepositories registry = registry(c -> {
            ssh(c);
            c.setHostKeyFingerprint("SHA256:" + "A".repeat(43));
        })) {
            Throwable failure = failure(() -> run(registry, GitOperation.CLONE));
            assertThat(failure)
                    .isInstanceOf(GitConnectorException.class)
                    .hasMessageContaining("host key was not accepted");
            assertThat(failure.getMessage()).doesNotContain("127.0.0.1");
        }
    }

    @Test
    void aPushAfterSomeoneElsePushedIsRejectedAndNothingIsForced() throws Exception {
        try (GitRepositories registry = registry(GiteaGitTest::http)) {
            String mine = cloneWorkspace(registry);
            String theirs = cloneWorkspace(registry);
            run(
                    registry,
                    GitOperation.WRITE_FILE,
                    "workspace",
                    theirs,
                    "path",
                    "theirs-" + System.nanoTime() + ".txt",
                    "content",
                    "1",
                    "commitMessage",
                    "Theirs");
            run(registry, GitOperation.PUSH, "workspace", theirs);
            String serverHead = gitea.headOfMain();

            run(
                    registry,
                    GitOperation.WRITE_FILE,
                    "workspace",
                    mine,
                    "path",
                    "mine-" + System.nanoTime() + ".txt",
                    "content",
                    "2",
                    "commitMessage",
                    "Mine");
            assertThatThrownBy(() -> run(registry, GitOperation.PUSH, "workspace", mine))
                    .isInstanceOf(GitConnectorException.class)
                    .hasMessageContaining("REJECTED_NONFASTFORWARD");
            assertThat(gitea.headOfMain()).isEqualTo(serverHead);

            // pulling fast-forwards nothing here (diverged); a fresh clone then pushes cleanly
            assertThatThrownBy(() -> run(registry, GitOperation.PULL, "workspace", mine))
                    .hasMessageContaining("cannot be fast-forwarded");
        }
    }

    private static Throwable failure(Runnable call) {
        try {
            call.run();
        } catch (GitConnectorException e) {
            return e;
        }
        throw new AssertionError("the call was accepted");
    }
}

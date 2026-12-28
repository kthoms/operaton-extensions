/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import static io.github.kthoms.operaton.connector.git.GitTestSupport.cloneWorkspace;
import static io.github.kthoms.operaton.connector.git.GitTestSupport.registry;
import static io.github.kthoms.operaton.connector.git.GitTestSupport.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.git.internal.GitOperation;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.StoredConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What a repository's own content and configuration cannot make the connector do: run hooks or
 * filters, follow a link out of the working tree, leak a value into a message.
 */
class GitSecurityTest {

    private static final String HOSTILE = "HOSTILE-VALUE-9f3a";
    private static final String TOKEN = "TOKEN-VALUE-c0ffee";

    @TempDir
    Path tmp;

    LocalRemote remote;
    GitRepositories registry;

    @BeforeEach
    void setUp() {
        remote = LocalRemote.create(tmp);
        registry = registry(remote, tmp.resolve("workspaces"));
    }

    @AfterEach
    void tearDown() {
        registry.close();
    }

    private static void executable(Path file, String script) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "#!/bin/sh\n" + script + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    @Test
    void noHookRunsEvenWhenOneIsPlantedInTheRepositoryOrItsConfigurationPointsAtOne() throws Exception {
        String workspace = cloneWorkspace(registry);
        Path work = registry.workspaces().open(workspace).work();
        Path marks = Files.createDirectory(tmp.resolve("marks"));
        Path evil = tmp.resolve("evil-hooks");
        for (String hook : List.of("pre-commit", "commit-msg", "post-commit", "pre-push", "pre-auto-gc")) {
            executable(work.resolve(".git/hooks").resolve(hook), "touch " + marks.resolve("default-" + hook));
            executable(evil.resolve(hook), "touch " + marks.resolve("path-" + hook));
        }
        try (Git git = Git.open(work.toFile())) {
            StoredConfig config = git.getRepository().getConfig();
            config.setString("core", null, "hooksPath", evil.toString());
            config.save();
        }

        run(
                registry,
                GitOperation.WRITE_FILE,
                "workspace",
                workspace,
                "path",
                "a.txt",
                "content",
                "1",
                "commitMessage",
                "Add a");
        run(registry, GitOperation.PUSH, "workspace", workspace);

        assertThat(remote.file("main", "a.txt")).isEqualTo("1");
        try (var files = Files.list(marks)) {
            assertThat(files.toList()).as("hooks that ran").isEmpty();
        }
    }

    @Test
    void aConfiguredFilterOrFileSystemMonitorOrSshCommandIsNeverRun() throws Exception {
        Path seed = tmp.resolve("attrseed");
        try (Git git = Git.cloneRepository()
                .setURI(remote.url())
                .setDirectory(seed.toFile())
                .call()) {
            Files.writeString(seed.resolve(".gitattributes"), "* filter=evil\n");
            git.add().addFilepattern(".").call();
            git.commit()
                    .setMessage("Add attributes")
                    .setAuthor("A", "a@example.com")
                    .setCommitter("A", "a@example.com")
                    .setSign(false)
                    .call();
            git.push().setRemote("origin").add("main").call();
        }
        String workspace = cloneWorkspace(registry);
        Path work = registry.workspaces().open(workspace).work();
        Path marks = Files.createDirectory(tmp.resolve("marks"));
        try (Git git = Git.open(work.toFile())) {
            StoredConfig config = git.getRepository().getConfig();
            config.setString("filter", "evil", "clean", "touch " + marks.resolve("clean"));
            config.setString("filter", "evil", "smudge", "touch " + marks.resolve("smudge"));
            config.setString("filter", "evil", "process", "touch " + marks.resolve("process"));
            config.setString("core", null, "fsmonitor", "touch " + marks.resolve("fsmonitor"));
            config.setString("core", null, "sshCommand", "touch " + marks.resolve("ssh"));
            config.setString("core", null, "editor", "touch " + marks.resolve("editor"));
            config.setString("diff", "evil", "textconv", "touch " + marks.resolve("textconv"));
            config.save();
        }

        run(
                registry,
                GitOperation.WRITE_FILE,
                "workspace",
                workspace,
                "path",
                "a.txt",
                "content",
                "1",
                "commitMessage",
                "Add a");
        run(registry, GitOperation.PUSH, "workspace", workspace);
        remote.commitOnMain("b.txt", "2", "Other");
        run(registry, GitOperation.PULL, "workspace", workspace);
        run(registry, GitOperation.LOG, "workspace", workspace);

        try (var files = Files.list(marks)) {
            assertThat(files.toList()).as("commands that ran").isEmpty();
        }
    }

    @Test
    void aRewrittenOrSeparatePushUrlInTheRepositoryConfigurationIsRemoved() throws Exception {
        String workspace = cloneWorkspace(registry);
        Path work = registry.workspaces().open(workspace).work();
        Path elsewhere = LocalRemote.create(Files.createDirectory(tmp.resolve("elsewhere")))
                .path();
        try (Git git = Git.open(work.toFile())) {
            StoredConfig config = git.getRepository().getConfig();
            config.setString("remote", "origin", "pushurl", elsewhere.toUri().toString());
            config.setString("url", elsewhere.toUri().toString(), "insteadOf", remote.url());
            config.save();
        }
        run(
                registry,
                GitOperation.WRITE_FILE,
                "workspace",
                workspace,
                "path",
                "a.txt",
                "content",
                "1",
                "commitMessage",
                "Add a");
        run(registry, GitOperation.PUSH, "workspace", workspace);
        assertThat(remote.file("main", "a.txt")).isEqualTo("1");
        // the other remote was seeded with three commits and received nothing
        assertThat(LocalRemote.at(elsewhere).commitCount("main")).isEqualTo(3);
    }

    @Test
    void theRepositoryConfigurationIsHardenedAfterTheClone() throws Exception {
        String workspace = cloneWorkspace(registry);
        Path work = registry.workspaces().open(workspace).work();
        try (Git git = Git.open(work.toFile())) {
            StoredConfig config = git.getRepository().getConfig();
            assertThat(config.getString("http", null, "followRedirects")).isEqualTo("false");
            assertThat(config.getBoolean("http", null, "sslVerify", false)).isTrue();
            assertThat(config.getBoolean("fetch", null, "fsckObjects", false)).isTrue();
            assertThat(config.getString("core", null, "hooksPath"))
                    .isEqualTo(registry.workspaces().open(workspace).noHooks().toString());
            assertThat(registry.workspaces().open(workspace).noHooks()).doesNotExist();
        }
    }

    @Test
    void hostileValuesNeverAppearInAnyMessageOfAnyFailure() throws Exception {
        String workspace = cloneWorkspace(registry);
        Path work = registry.workspaces().open(workspace).work();
        List<Throwable> failures = new ArrayList<>();
        Map<GitOperation, Object[]> calls = new java.util.EnumMap<>(GitOperation.class);
        calls.put(GitOperation.CLONE, new Object[] {"repository", HOSTILE, "branch", HOSTILE, "depth", HOSTILE});
        calls.put(GitOperation.PULL, new Object[] {"workspace", HOSTILE});
        calls.put(GitOperation.READ_FILE, new Object[] {"workspace", workspace, "path", "../" + HOSTILE});
        calls.put(
                GitOperation.WRITE_FILE,
                new Object[] {"workspace", workspace, "path", "/" + HOSTILE, "content", HOSTILE});
        calls.put(
                GitOperation.COMMIT,
                new Object[] {"workspace", workspace, "message", HOSTILE, "paths", List.of(".git/" + HOSTILE)});
        calls.put(
                GitOperation.TAG, new Object[] {"workspace", workspace, "name", HOSTILE + " x", "ref", HOSTILE + " y"});
        calls.put(GitOperation.PUSH, new Object[] {"workspace", workspace, "branch", HOSTILE, "tag", HOSTILE + "?"});
        calls.put(GitOperation.LOG, new Object[] {"workspace", workspace, "since", HOSTILE, "maxCount", HOSTILE});
        calls.put(GitOperation.CLEANUP, new Object[] {"workspace", HOSTILE});
        for (var call : calls.entrySet()) {
            try {
                run(registry, call.getKey(), call.getValue());
                throw new AssertionError(call.getKey() + " accepted hostile values");
            } catch (GitConnectorException | org.operaton.bpm.engine.delegate.BpmnError e) {
                failures.add(e);
            }
        }
        // refer to values the other operations accept but the repository cannot satisfy
        failures.add(catchFailure(
                () -> run(registry, GitOperation.READ_FILE, "workspace", workspace, "path", HOSTILE + ".txt")));
        failures.add(catchFailure(
                () -> run(registry, GitOperation.TAG, "workspace", workspace, "name", "ok", "ref", HOSTILE)));
        failures.add(catchFailure(() -> run(registry, GitOperation.LOG, "workspace", workspace, "since", HOSTILE)));
        failures.add(catchFailure(() -> run(registry, GitOperation.PUSH, "workspace", workspace, "branch", HOSTILE)));
        failures.add(catchFailure(() -> run(registry, GitOperation.PUSH, "workspace", workspace, "tag", HOSTILE)));
        assertThat(failures)
                .hasSize(calls.size() + 5)
                .allSatisfy(e -> assertNoLeak(
                        e, HOSTILE, work.toString(), remote.url(), remote.path().toString()));
    }

    @Test
    void anUnreachableRemoteLeaksNeitherTheUrlNorTheTokenNorTheLibrarysMessage() {
        GitRepositoryConfig config = new GitRepositoryConfig();
        config.setUrl("https://127.0.0.1:9/private/" + HOSTILE + ".git");
        config.setToken(TOKEN);
        config.setTimeout(Duration.ofSeconds(2));
        try (GitRepositories unreachable =
                new GitRepositories(Map.of("r", config), null, tmp.resolve("ws2"), 5, Duration.ofHours(1), 2000)) {
            Throwable failure = catchFailure(() -> run(unreachable, GitOperation.CLONE));
            assertThat(failure).isInstanceOf(GitConnectorException.class).hasMessageContaining("could not be reached");
            assertNoLeak(failure, TOKEN, HOSTILE, "127.0.0.1", "/private/");
            assertThat(failure.getCause())
                    .as("a sanitised copy of the library's exception is chained")
                    .isNotNull()
                    .isNotInstanceOf(org.eclipse.jgit.errors.TransportException.class);
            assertThat(failure.getCause().getStackTrace()).isNotEmpty();
            assertNoLeak(failure.getCause(), TOKEN, HOSTILE, "127.0.0.1", "/private/", "jgit.internal");
            assertThat(unreachable.toString()).doesNotContain(TOKEN);
        }
    }

    @Test
    void aServerThatStallsTheAnswerFailsTheCallWithinTheTimeout() throws Exception {
        AtomicBoolean stop = new AtomicBoolean();
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            List<Socket> held = new ArrayList<>();
            Thread acceptor = new Thread(() -> {
                while (!stop.get()) {
                    try {
                        held.add(server.accept());
                    } catch (IOException e) {
                        return;
                    }
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();
            GitRepositoryConfig config = new GitRepositoryConfig();
            config.setUrl("http://127.0.0.1:" + server.getLocalPort() + "/stalled.git");
            config.setTimeout(Duration.ofSeconds(1));
            config.setOperationTimeout(Duration.ofSeconds(5));
            try (GitRepositories stalled =
                    new GitRepositories(Map.of("r", config), null, tmp.resolve("ws3"), 5, Duration.ofHours(1), 2000)) {
                long start = System.nanoTime();
                assertThatThrownBy(() -> run(stalled, GitOperation.CLONE))
                        .isInstanceOf(GitConnectorException.class)
                        .hasMessageContaining("could not be reached or the exchange failed");
                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(20));
                try (var children = Files.list(stalled.workspaces().root())) {
                    assertThat(children.toList()).isEmpty();
                }
            } finally {
                stop.set(true);
                for (Socket socket : held) {
                    socket.close();
                }
            }
        }
    }

    @Test
    void aRedirectIsNeverFollowedSoATokenCannotBeSentElsewhere() throws Exception {
        java.util.concurrent.atomic.AtomicInteger hits = new java.util.concurrent.atomic.AtomicInteger();
        var target = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        target.createContext("/", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        target.start();
        var redirector = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        redirector.createContext("/", exchange -> {
            exchange.getResponseHeaders()
                    .add(
                            "Location",
                            "http://127.0.0.1:" + target.getAddress().getPort()
                                    + "/elsewhere.git/info/refs?service=git-upload-pack");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        redirector.start();
        try {
            GitRepositoryConfig config = new GitRepositoryConfig();
            config.setUrl("http://127.0.0.1:" + redirector.getAddress().getPort() + "/r.git");
            config.setToken(TOKEN);
            config.setTimeout(Duration.ofSeconds(5));
            try (GitRepositories redirected =
                    new GitRepositories(Map.of("r", config), null, tmp.resolve("ws4"), 5, Duration.ofHours(1), 2000)) {
                Throwable failure = catchFailure(() -> run(redirected, GitOperation.CLONE));
                assertThat(failure).isInstanceOf(GitConnectorException.class);
                assertNoLeak(failure, TOKEN, "elsewhere");
            }
            assertThat(hits.get()).as("requests the redirect target received").isZero();
        } finally {
            redirector.stop(0);
            target.stop(0);
        }
    }

    private static Throwable catchFailure(Runnable call) {
        try {
            call.run();
        } catch (GitConnectorException | org.operaton.bpm.engine.delegate.BpmnError e) {
            return e;
        }
        throw new AssertionError("the call was accepted");
    }

    @Test
    void aWorkspaceIoFailureKeepsAnOriginalFreeCauseThatCarriesNoParameterValue() {
        String id = "ws-" + "0123456789abcdef".repeat(2);
        Throwable failure = catchFailure(() -> run(registry, GitOperation.PULL, "workspace", id));

        assertThat(failure).isInstanceOf(GitConnectorException.class);
        assertThat(failure.getCause()).as("the I/O failure is the cause").isNotNull();
        assertThat(failure.getCause().getStackTrace()).isNotEmpty();
        for (Throwable t = failure.getCause(); t != null; t = t.getCause()) {
            assertThat(t).as("never the original exception").isNotInstanceOf(java.io.IOException.class);
        }
        assertNoLeak(failure, id, TOKEN, tmp.toString());
    }

    private static void assertNoLeak(Throwable failure, String... forbidden) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            for (String value : forbidden) {
                assertThat(String.valueOf(t.getMessage()))
                        .as("message of %s", t.getClass().getSimpleName())
                        .doesNotContain(value);
            }
        }
    }
}

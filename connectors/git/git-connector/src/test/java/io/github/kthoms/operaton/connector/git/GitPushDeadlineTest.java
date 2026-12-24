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

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.git.internal.GitOperation;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.transport.PacketLineOut;
import org.eclipse.jgit.transport.ReceivePack;
import org.eclipse.jgit.transport.RefAdvertiser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A push of a branch and a tag is bounded by one operation timeout: the server of the test (JGit's receive-pack over
 * smart HTTP) answers the branch push slowly and never answers the tag push.
 */
class GitPushDeadlineTest {

    @TempDir
    Path tmp;

    @Test
    void aServerThatStallsTheSecondPushFailsTheCallWithinOneOperationTimeout() throws Exception {
        LocalRemote remote = LocalRemote.create(tmp);
        Path workspaces = tmp.resolve("workspaces");
        String workspace;
        // the workspace is made against the local remote, the push goes to the stalling server: the remote URL is
        // set from the repository's configuration every time the workspace is opened
        try (GitRepositories local = registry(remote, workspaces)) {
            workspace = cloneWorkspace(local);
            run(
                    local,
                    GitOperation.WRITE_FILE,
                    "workspace",
                    workspace,
                    "path",
                    "release.txt",
                    "content",
                    "1",
                    "commitMessage",
                    "Release");
            run(local, GitOperation.TAG, "workspace", workspace, "name", "v1");
        }

        AtomicInteger posts = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        try (Repository bare = new FileRepositoryBuilder()
                .setGitDir(remote.path().toFile())
                .setBare()
                .build()) {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                try {
                    handle(exchange, bare, posts, release);
                } catch (RuntimeException | IOException e) {
                    exchange.close();
                }
            });
            server.start();
            try {
                GitRepositoryConfig config = new GitRepositoryConfig();
                config.setUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/remote.git");
                config.setAuthorName(GitTestSupport.AUTHOR_NAME);
                config.setAuthorEmail(GitTestSupport.AUTHOR_EMAIL);
                config.setTimeout(Duration.ofSeconds(4));
                config.setOperationTimeout(Duration.ofSeconds(5));
                try (GitRepositories pushing =
                        new GitRepositories(Map.of("r", config), null, workspaces, 20, Duration.ofHours(1), 2000)) {
                    long start = System.nanoTime();
                    assertThatThrownBy(() -> run(
                                    pushing, GitOperation.PUSH, "workspace", workspace, "branch", "main", "tag", "v1"))
                            .isInstanceOf(GitConnectorException.class);
                    Duration took = Duration.ofNanos(System.nanoTime() - start);

                    assertThat(posts.get())
                            .as("the branch push reached the server and the tag push too")
                            .isEqualTo(2);
                    // 3 s for the branch push, then the tag push with the 2 s that are left: one operation timeout
                    // (5 s) plus slack; counted per push it would be 3 s + 4 s
                    assertThat(took).isLessThan(Duration.ofMillis(6500));
                }
            } finally {
                release.countDown();
                server.stop(0);
            }
        }
    }

    @Test
    void aPullThatWaitedForTheWorkspaceLockFailsWithinOneOperationTimeout() throws Exception {
        LocalRemote remote = LocalRemote.create(tmp);
        Path workspaces = tmp.resolve("workspaces");
        String workspace;
        try (GitRepositories local = registry(remote, workspaces)) {
            workspace = cloneWorkspace(local);
        }
        CountDownLatch release = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        try {
            GitRepositoryConfig config = new GitRepositoryConfig();
            config.setUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/remote.git");
            config.setTimeout(Duration.ofSeconds(4));
            config.setOperationTimeout(Duration.ofSeconds(5));
            try (GitRepositories pulling =
                    new GitRepositories(Map.of("r", config), null, workspaces, 20, Duration.ofHours(1), 2000)) {
                CountDownLatch held = new CountDownLatch(1);
                Thread holder = new Thread(() -> pulling.workspaces()
                        .locked(pulling.workspaces().open(workspace), Duration.ofSeconds(10), () -> {
                            held.countDown();
                            try {
                                Thread.sleep(3500);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            return null;
                        }));
                holder.start();
                assertThat(held.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

                long start = System.nanoTime();
                assertThatThrownBy(() -> run(pulling, GitOperation.PULL, "workspace", workspace))
                        .isInstanceOf(GitConnectorException.class);
                Duration took = Duration.ofNanos(System.nanoTime() - start);
                holder.join();

                // 3.5 s of lock wait, then the fetch with the 1 s that is left (rounded down); a fresh deadline would
                // give
                // 3.5 s + 4 s = 7.5 s
                assertThat(took).isLessThan(Duration.ofMillis(6500));
            }
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    private static void handle(HttpExchange exchange, Repository bare, AtomicInteger posts, CountDownLatch release)
            throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (path.endsWith("/info/refs")) {
            ReceivePack rp = new ReceivePack(bare);
            rp.setBiDirectionalPipe(false);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PacketLineOut pckOut = new PacketLineOut(out);
            pckOut.writeString("# service=git-receive-pack\n");
            pckOut.end();
            rp.sendAdvertisedRefs(new RefAdvertiser.PacketLineOutRefAdvertiser(pckOut));
            reply(exchange, "application/x-git-receive-pack-advertisement", out.toByteArray());
        } else if (path.endsWith("/git-receive-pack")) {
            int n = posts.incrementAndGet();
            InputStream in = exchange.getRequestBody();
            if ("gzip".equals(exchange.getRequestHeaders().getFirst("Content-Encoding"))) {
                in = new GZIPInputStream(in);
            }
            if (n == 1) {
                ReceivePack rp = new ReceivePack(bare);
                rp.setBiDirectionalPipe(false);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                rp.receive(in, out, null);
                sleep(3000);
                reply(exchange, "application/x-git-receive-pack-result", out.toByteArray());
            } else {
                in.readAllBytes();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                exchange.close();
            }
        } else {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void reply(HttpExchange exchange, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", type);
        exchange.getResponseHeaders().add("Cache-Control", "no-cache");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}

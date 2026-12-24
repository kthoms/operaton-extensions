/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.git.GitConnectorException;
import io.github.kthoms.operaton.connector.git.GitLimitExceededException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkspacesTest {

    @TempDir
    Path tmp;

    @Test
    void creatingUpToTheCapWorksAndOneMoreFails() {
        try (Workspaces workspaces = new Workspaces(tmp, 3, Duration.ofHours(1))) {
            workspaces.create("r");
            workspaces.create("r");
            workspaces.create("r");
            assertThatThrownBy(() -> workspaces.create("r"))
                    .isInstanceOf(GitLimitExceededException.class)
                    .hasMessageContaining("max-workspaces");
        }
    }

    @Test
    void aDeletedWorkspaceFreesItsSlotAndDeletingTwiceIsHarmless() {
        try (Workspaces workspaces = new Workspaces(tmp, 1, Duration.ofHours(1))) {
            Workspaces.Workspace first = workspaces.create("r");
            assertThat(workspaces.delete(first)).isTrue();
            assertThat(workspaces.delete(first)).isFalse();
            assertThat(first.dir()).doesNotExist();
            assertThat(workspaces.create("r").work()).isDirectory();
        }
    }

    @Test
    void anOpenWorkspaceKnowsItsRepository() {
        try (Workspaces workspaces = new Workspaces(tmp, 3, Duration.ofHours(1))) {
            Workspaces.Workspace created = workspaces.create("releases");
            assertThat(workspaces.open(created.id()).repository()).isEqualTo("releases");
            assertThat(workspaces.openIfExists(created.id())).isPresent();
            workspaces.delete(created);
            assertThat(workspaces.openIfExists(created.id())).isEmpty();
            assertThatThrownBy(() -> workspaces.open(created.id()))
                    .isInstanceOf(GitConnectorException.class)
                    .hasMessageContaining("does not exist");
        }
    }

    @Test
    void onlyIdsOfTheDocumentedShapeAreOpened() {
        try (Workspaces workspaces = new Workspaces(tmp, 3, Duration.ofHours(1))) {
            for (String id :
                    new String[] {"../etc", "ws-../x", "ws-" + "g".repeat(32), "ws-" + "a".repeat(31), "", "/tmp"}) {
                assertThatThrownBy(() -> workspaces.open(id))
                        .isInstanceOf(GitConnectorException.class)
                        .hasMessageContaining("parameter 'workspace'");
                assertThatThrownBy(() -> workspaces.openIfExists(id)).isInstanceOf(GitConnectorException.class);
            }
            assertThatThrownBy(() -> workspaces.open(null)).isInstanceOf(GitConnectorException.class);
        }
    }

    @Test
    void anExpiredWorkspaceIsRemovedWhenTheNextOneIsCreated() throws IOException {
        try (Workspaces workspaces = new Workspaces(tmp, 5, Duration.ofMinutes(1))) {
            Workspaces.Workspace old = workspaces.create("r");
            Workspaces.Workspace fresh = workspaces.create("r");
            Files.setLastModifiedTime(
                    old.dir().resolve("repository"), FileTime.from(Instant.now().minus(Duration.ofMinutes(5))));
            workspaces.create("r");
            assertThat(old.dir()).doesNotExist();
            assertThat(fresh.dir()).exists();
        }
    }

    @Test
    void anExpiredWorkspaceThatCannotBeRemovedFailsTheCreateAndNamesTheProperty() throws IOException {
        try (Workspaces workspaces = new Workspaces(tmp, 5, Duration.ofMinutes(1))) {
            Workspaces.Workspace old = workspaces.create("r");
            Path locked = Files.createDirectory(old.work().resolve("locked"));
            Files.writeString(locked.resolve("f"), "x");
            Files.setLastModifiedTime(
                    old.dir().resolve("repository"), FileTime.from(Instant.now().minus(Duration.ofMinutes(5))));
            // a directory that cannot be written to: its entries cannot be removed
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("r-x------"));
            try {
                assertThatThrownBy(() -> workspaces.create("r"))
                        .isInstanceOf(GitConnectorException.class)
                        .hasMessageContaining("workspace-max-age")
                        .hasMessageContaining("could not be removed")
                        .hasCauseInstanceOf(RuntimeException.class);
                assertThat(old.dir())
                        .as("the workspace that could not be removed is still there")
                        .exists();
                assertThat(old.dir().resolve("repository"))
                        .as("the marker goes last, so the leftover still counts as expired")
                        .exists();
                assertThatThrownBy(() -> workspaces.create("r"))
                        .as("a second create fails the same way")
                        .isInstanceOf(GitConnectorException.class)
                        .hasMessageContaining("workspace-max-age");
            } finally {
                Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
            }
            // writable again: git-cleanup (openIfExists + delete) removes the leftover
            Workspaces.Workspace found = workspaces.openIfExists(old.id()).orElseThrow();
            assertThat(workspaces.delete(found)).isTrue();
            assertThat(old.dir()).doesNotExist();
            assertThat(workspaces.create("r").dir()).exists();
        }
    }

    @Test
    void twoThreadsRemovingTheSameWorkspaceBothReturnWithoutAnException() throws Exception {
        try (Workspaces workspaces = new Workspaces(tmp, 5, Duration.ofHours(1))) {
            for (int round = 0; round < 20; round++) {
                Workspaces.Workspace workspace = workspaces.create("r");
                for (int i = 0; i < 30; i++) {
                    Path sub = Files.createDirectories(workspace.work().resolve("d" + i));
                    Files.writeString(sub.resolve("f"), "x");
                }
                CountDownLatch start = new CountDownLatch(1);
                java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
                try {
                    var first = pool.submit(() -> {
                        start.await();
                        Workspaces.deleteTree(workspace.dir());
                        return null;
                    });
                    var second = pool.submit(() -> {
                        start.await();
                        Workspaces.deleteTree(workspace.dir());
                        return null;
                    });
                    start.countDown();
                    first.get(30, java.util.concurrent.TimeUnit.SECONDS);
                    second.get(30, java.util.concurrent.TimeUnit.SECONDS);
                } finally {
                    pool.shutdownNow();
                }
                assertThat(workspace.dir()).doesNotExist();
            }
        }
    }

    @Test
    void anUnfinishedWorkspaceOfACrashIsSweptByItsAgeAndAFreshOneIsNot() throws IOException {
        Path old = Files.createDirectory(tmp.resolve(".new-ws-" + "a".repeat(32)));
        Files.writeString(old.resolve("repository"), "r");
        Files.setLastModifiedTime(old, FileTime.from(Instant.now().minus(Duration.ofHours(3))));
        Path fresh = Files.createDirectory(tmp.resolve(".new-ws-" + "b".repeat(32)));
        try (Workspaces workspaces = new Workspaces(tmp, 5, Duration.ofHours(1))) {
            assertThat(old).doesNotExist();
            assertThat(fresh).exists();
            assertThat(workspaces.create("r").dir())
                    .as("a made workspace has its id as name")
                    .exists();
        }
    }

    @Test
    void aDirectoryWithoutMarkerIsAPartlyRemovedWorkspaceThatIsSweptAndCanBeCleanedUp() throws IOException {
        try (Workspaces workspaces = new Workspaces(tmp, 5, Duration.ofHours(1))) {
            Workspaces.Workspace partly = workspaces.create("r");
            Files.delete(partly.dir().resolve("repository"));

            assertThat(workspaces.openIfExists(partly.id())).isPresent();
            workspaces.sweep();
            assertThat(partly.dir()).as("expired whatever its age").doesNotExist();
        }
    }

    @Test
    void aWorkspaceInUseIsNotSweptAndUsingItRenewsIt() throws Exception {
        try (Workspaces workspaces = new Workspaces(tmp, 5, Duration.ofMinutes(1))) {
            Workspaces.Workspace busy = workspaces.create("r");
            Files.setLastModifiedTime(
                    busy.dir().resolve("repository"),
                    FileTime.from(Instant.now().minus(Duration.ofMinutes(5))));
            CountDownLatch inside = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            AtomicBoolean ok = new AtomicBoolean();
            Thread holder = new Thread(() -> workspaces.locked(busy, Duration.ofSeconds(5), () -> {
                inside.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                ok.set(true);
                return null;
            }));
            holder.start();
            inside.await();
            workspaces.sweep();
            assertThat(busy.dir()).exists();
            release.countDown();
            holder.join();
            assertThat(ok).isTrue();

            workspaces.open(busy.id());
            workspaces.sweep();
            assertThat(busy.dir()).exists();
        }
    }

    @Test
    void anotherOperationOnTheSameWorkspaceWaitsAndThenFails() throws Exception {
        try (Workspaces workspaces = new Workspaces(tmp, 5, Duration.ofHours(1))) {
            Workspaces.Workspace workspace = workspaces.create("r");
            CountDownLatch inside = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread holder = new Thread(() -> workspaces.locked(workspace, Duration.ofSeconds(5), () -> {
                inside.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return null;
            }));
            holder.start();
            inside.await();
            assertThatThrownBy(() -> workspaces.locked(workspace, Duration.ofMillis(100), () -> "never"))
                    .isInstanceOf(GitLimitExceededException.class)
                    .hasMessageContaining("operation-timeout");
            release.countDown();
            holder.join();
            assertThat(workspaces.locked(workspace, Duration.ofMillis(100), () -> "ok"))
                    .isEqualTo("ok");
        }
    }

    @Test
    void theLockOfAWorkspaceSurvivesItsDeletionWhileAnotherThreadHoldsIt() throws Exception {
        try (Workspaces workspaces = new Workspaces(tmp, 5, Duration.ofHours(1))) {
            Workspaces.Workspace workspace = workspaces.create("r");
            CountDownLatch inside = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread holder = new Thread(() -> workspaces.locked(workspace, Duration.ofSeconds(5), () -> {
                inside.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return null;
            }));
            holder.start();
            inside.await();
            assertThat(workspaces.delete(workspace)).isTrue();
            assertThat(workspaces.lockEntries()).as("the entry of a held lock").isEqualTo(1);
            // a removed entry would give this call a second lock for the same id, and it would succeed
            assertThatThrownBy(() -> workspaces.locked(workspace, Duration.ofMillis(100), () -> "second holder"))
                    .isInstanceOf(GitLimitExceededException.class);
            release.countDown();
            holder.join();
            assertThat(workspaces.lockEntries())
                    .as("nothing holds or awaits a lock")
                    .isZero();
        }
    }

    @Test
    void noLockEntryIsLeftBehindByCallsThatTimeOutFailOrAreSwept() throws Exception {
        try (Workspaces workspaces = new Workspaces(tmp, 5, Duration.ofMinutes(1))) {
            Workspaces.Workspace workspace = workspaces.create("r");
            assertThatThrownBy(() -> workspaces.locked(workspace, Duration.ofSeconds(1), () -> {
                        throw new GitConnectorException("the action failed");
                    }))
                    .isInstanceOf(GitConnectorException.class);
            workspaces.locked(workspace, Duration.ofSeconds(1), () -> null);
            workspaces.delete(workspace);
            workspaces.locked(workspace, Duration.ofSeconds(1), () -> null); // a deleted id
            Workspaces.Workspace old = workspaces.create("r");
            Files.setLastModifiedTime(
                    old.dir().resolve("repository"), FileTime.from(Instant.now().minus(Duration.ofMinutes(5))));
            workspaces.sweep();
            assertThat(old.dir()).doesNotExist();
            assertThat(workspaces.lockEntries()).isZero();
        }
    }

    @Test
    void aPrivateTemporaryDirectoryIsRemovedOnCloseAndCloseIsIdempotent() {
        Workspaces workspaces = new Workspaces(null, 3, Duration.ofHours(1));
        Workspaces.Workspace workspace = workspaces.create("r");
        Path root = workspaces.root();
        assertThat(workspace.dir()).exists();
        workspaces.close();
        workspaces.close();
        assertThat(root).doesNotExist();
        assertThatThrownBy(() -> workspaces.create("r")).isInstanceOf(GitConnectorException.class);
    }

    @Test
    void aConfiguredDirectoryIsKeptOnClose() {
        Workspaces workspaces = new Workspaces(tmp, 3, Duration.ofHours(1));
        Workspaces.Workspace workspace = workspaces.create("r");
        workspaces.close();
        assertThat(workspace.dir()).exists();
    }

    @Test
    void aRelativeDirectoryIsRefused() {
        assertThatThrownBy(() -> new Workspaces(Path.of("relative/dir"), 3, Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("workspace-directory must be an absolute path");
    }

    @Test
    void symbolicLinksInsideAWorkspaceAreNotFollowedWhenItIsDeleted() throws IOException {
        try (Workspaces workspaces = new Workspaces(tmp, 3, Duration.ofHours(1))) {
            Path outside = Files.createDirectory(tmp.resolve("outside"));
            Files.writeString(outside.resolve("keep.txt"), "keep");
            Workspaces.Workspace workspace = workspaces.create("r");
            Files.createSymbolicLink(workspace.work().resolve("link"), outside);
            workspaces.delete(workspace);
            assertThat(workspace.dir()).doesNotExist();
            assertThat(outside.resolve("keep.txt")).exists();
        }
    }
}

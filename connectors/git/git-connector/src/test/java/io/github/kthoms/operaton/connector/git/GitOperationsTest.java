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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.delegate.BpmnError;

/** The operations against a local bare repository: every effect is checked in the remote or in the working tree. */
class GitOperationsTest {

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

    private Path work(String workspace) {
        return registry.workspaces().open(workspace).work();
    }

    // ---------------------------------------------------------------- failure lead

    /** The class: every failure of every operation leads with the operation id, and with the repository once known. */
    @Test
    void everyOperationsFailureLeadsWithItsIdAndNamesTheRepositoryOnceKnown() {
        String hostile = "HOSTILE-VALUE-5e11";
        String workspace = cloneWorkspace(registry);
        Map<GitOperation, Object[]> calls = new java.util.EnumMap<>(GitOperation.class);
        calls.put(GitOperation.CLONE, new Object[] {"repository", "r", "branch", hostile + " x"});
        calls.put(GitOperation.READ_FILE, new Object[] {"workspace", workspace, "path", "../" + hostile});
        calls.put(
                GitOperation.WRITE_FILE,
                new Object[] {"workspace", workspace, "path", "/" + hostile, "content", hostile});
        calls.put(
                GitOperation.COMMIT,
                new Object[] {"workspace", workspace, "message", "m", "paths", List.of(".git/" + hostile)});
        calls.put(GitOperation.TAG, new Object[] {"workspace", workspace, "name", hostile + " x"});
        calls.put(GitOperation.PUSH, new Object[] {"workspace", workspace, "tag", hostile + " x"});
        calls.put(GitOperation.LOG, new Object[] {"workspace", workspace, "maxCount", hostile});
        // the repository is not known when the workspace itself is refused
        calls.put(GitOperation.PULL, new Object[] {"workspace", hostile});
        calls.put(GitOperation.CLEANUP, new Object[] {"workspace", hostile});

        assertThat(calls.keySet())
                .as("an operation without a case here")
                .containsExactlyInAnyOrder(GitOperation.values());
        for (var call : calls.entrySet()) {
            GitOperation operation = call.getKey();
            boolean known = operation != GitOperation.PULL && operation != GitOperation.CLEANUP;
            assertThatThrownBy(() -> run(registry, operation, call.getValue()))
                    .as(operation.id())
                    .isInstanceOf(GitConnectorException.class)
                    .satisfies(e -> {
                        assertThat(e.getMessage()).startsWith(operation.id());
                        assertThat(e.getMessage()).doesNotContain(hostile);
                        if (known) {
                            assertThat(e.getMessage()).startsWith(operation.id() + " on repository 'r': ");
                        }
                    });
        }
    }

    // ---------------------------------------------------------------- clone

    @Test
    void cloneChecksOutTheDefaultBranchAndReturnsTheWorkspace() throws IOException {
        Map<String, Object> result = run(registry, GitOperation.CLONE, "repository", "r");

        assertThat(result.keySet()).containsExactly("workspace", "repository", "branch", "commitId");
        assertThat(result.get("repository")).isEqualTo("r");
        assertThat(result.get("branch")).isEqualTo("main");
        assertThat(result.get("commitId")).isEqualTo(remote.head("main"));
        assertThat((String) result.get("workspace")).matches("ws-[0-9a-f]{32}");
        assertThat(Files.readString(work((String) result.get("workspace")).resolve("deploy/values.yaml")))
                .isEqualTo(LocalRemote.VALUES_V2);
    }

    @Test
    void theRepositoryParameterIsOptionalWithOneRepositoryAndMustNameAConfiguredOne() {
        assertThat(run(registry, GitOperation.CLONE)).containsKey("workspace");
        assertThatThrownBy(() -> run(registry, GitOperation.CLONE, "repository", "HOSTILE-name"))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("not configured")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("HOSTILE"));
    }

    @Test
    void cloneOfAnotherBranchNeedsItToExistOnTheRemote() throws Exception {
        try (var git = org.eclipse.jgit.api.Git.open(remote.path().toFile())) {
            git.branchCreate()
                    .setName("release")
                    .setStartPoint("refs/heads/main")
                    .call();
        }
        assertThat(run(registry, GitOperation.CLONE, "branch", "release").get("branch"))
                .isEqualTo("release");
        assertThatThrownBy(() -> run(registry, GitOperation.CLONE, "branch", "nope"))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("does not exist on the remote");
    }

    @Test
    void aFailedCloneLeavesNoWorkspaceBehind() throws IOException {
        assertThatThrownBy(() -> run(registry, GitOperation.CLONE, "branch", "nope"))
                .isInstanceOf(GitConnectorException.class);
        try (var children = Files.list(registry.workspaces().root())) {
            assertThat(children.toList()).isEmpty();
        }
    }

    @Test
    void theDepthLimitsTheHistoryAndItsBoundIsEnforced() {
        String shallow = cloneWorkspace(registry, "depth", 1);
        assertThat(run(registry, GitOperation.LOG, "workspace", shallow).get("commitCount"))
                .isEqualTo(1);
        String deep = cloneWorkspace(registry, "depth", 2);
        assertThat(run(registry, GitOperation.LOG, "workspace", deep).get("commitCount"))
                .isEqualTo(2);
        String full = cloneWorkspace(registry);
        assertThat(run(registry, GitOperation.LOG, "workspace", full).get("commitCount"))
                .isEqualTo(3);

        try (GitRepositories capped = registry(remote, tmp.resolve("capped"), c -> {
            c.setMaxCloneDepth(5);
            c.setCloneDepth(5);
        })) {
            assertThat(cloneWorkspace(capped, "depth", 5)).isNotNull();
            assertThatThrownBy(() -> run(capped, GitOperation.CLONE, "depth", 6))
                    .isInstanceOf(GitLimitExceededException.class)
                    .hasMessageContaining("max-clone-depth");
            assertThatThrownBy(() -> run(capped, GitOperation.CLONE, "depth", 0))
                    .isInstanceOf(GitLimitExceededException.class);
        }
    }

    @Test
    void theNumberOfFilesIsBoundedBeforeAnythingIsCheckedOut() {
        // the remote holds README.md and deploy/values.yaml: two files
        try (GitRepositories exact = registry(remote, tmp.resolve("exact"), c -> c.setMaxFiles(2))) {
            assertThat(cloneWorkspace(exact)).isNotNull();
        }
        try (GitRepositories tooSmall = registry(remote, tmp.resolve("small"), c -> c.setMaxFiles(1))) {
            assertThatThrownBy(() -> run(tooSmall, GitOperation.CLONE))
                    .isInstanceOf(GitLimitExceededException.class)
                    .hasMessageContaining("max-files");
        }
    }

    @Test
    void theSizeOfTheRepositoryIsBoundedAndTheWorkspaceRemoved() throws Exception {
        byte[] noise = new byte[3 * 1024 * 1024];
        new java.util.Random(42).nextBytes(noise);
        Path seed = tmp.resolve("noise");
        try (var git = org.eclipse.jgit.api.Git.cloneRepository()
                .setURI(remote.url())
                .setDirectory(seed.toFile())
                .call()) {
            Files.write(seed.resolve("noise.bin"), noise);
            git.add().addFilepattern(".").call();
            git.commit()
                    .setMessage("Add noise")
                    .setAuthor("A", "a@example.com")
                    .setCommitter("A", "a@example.com")
                    .setSign(false)
                    .call();
            git.push().setRemote("origin").add("main").call();
        }
        try (GitRepositories small = registry(remote, tmp.resolve("bytes"), c -> c.setMaxCloneBytes(1024 * 1024))) {
            assertThatThrownBy(() -> run(small, GitOperation.CLONE))
                    .isInstanceOf(GitLimitExceededException.class)
                    .hasMessageContaining("max-clone-bytes");
            try (var children = Files.list(small.workspaces().root())) {
                assertThat(children.toList()).isEmpty();
            }
        }
        try (GitRepositories enough =
                registry(remote, tmp.resolve("enough"), c -> c.setMaxCloneBytes(16 * 1024 * 1024))) {
            assertThat(cloneWorkspace(enough)).isNotNull();
        }
    }

    // ------------------------------------------------------------ read file

    @Test
    void readFileReturnsTheTextAndItsSize() {
        String workspace = cloneWorkspace(registry);
        Map<String, Object> result =
                run(registry, GitOperation.READ_FILE, "workspace", workspace, "path", "deploy/values.yaml");
        assertThat(result.keySet()).containsExactly("exists", "content", "size");
        assertThat(result.get("exists")).isEqualTo(true);
        assertThat(result.get("content")).isEqualTo(LocalRemote.VALUES_V2);
        assertThat(result.get("size")).isEqualTo((long) LocalRemote.VALUES_V2.length());
    }

    @Test
    void aMissingFileFailsReturnsOrRaisesABpmnErrorAsAsked() {
        String workspace = cloneWorkspace(registry);
        assertThatThrownBy(() -> run(registry, GitOperation.READ_FILE, "workspace", workspace, "path", "nope.txt"))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("does not exist");
        assertThat(run(
                        registry,
                        GitOperation.READ_FILE,
                        "workspace",
                        workspace,
                        "path",
                        "nope.txt",
                        "onMissing",
                        "return"))
                .containsEntry("exists", false)
                .doesNotContainKey("content");
        assertThatThrownBy(() -> run(
                        registry,
                        GitOperation.READ_FILE,
                        "workspace",
                        workspace,
                        "path",
                        "nope.txt",
                        "onMissing",
                        "bpmn-error"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("GIT_FILE_NOT_FOUND"));
        assertThatThrownBy(() -> run(
                        registry,
                        GitOperation.READ_FILE,
                        "workspace",
                        workspace,
                        "path",
                        "nope.txt",
                        "onMissing",
                        "bpmn-error",
                        "errorCode",
                        "NO_VALUES"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("NO_VALUES"));
        assertThatThrownBy(() -> run(
                        registry, GitOperation.READ_FILE, "workspace", workspace, "path", "x", "onMissing", "ignore"))
                .hasMessageContaining("'onMissing' must be one of");
    }

    @Test
    void aFileAtTheSizeCapIsReadAndOneByteMoreIsRefused() throws IOException {
        try (GitRepositories capped = registry(remote, tmp.resolve("cap"), c -> c.setMaxFileBytes(10))) {
            String workspace = cloneWorkspace(capped);
            Files.writeString(capped.workspaces().open(workspace).work().resolve("ten.txt"), "0123456789");
            Files.writeString(capped.workspaces().open(workspace).work().resolve("eleven.txt"), "0123456789a");
            assertThat(run(capped, GitOperation.READ_FILE, "workspace", workspace, "path", "ten.txt")
                            .get("content"))
                    .isEqualTo("0123456789");
            assertThatThrownBy(() -> run(capped, GitOperation.READ_FILE, "workspace", workspace, "path", "eleven.txt"))
                    .isInstanceOf(GitLimitExceededException.class)
                    .hasMessageContaining("max-file-bytes");
        }
    }

    @Test
    void aFileThatIsNotUtf8TextOrNotAFileIsRefused() throws IOException {
        String workspace = cloneWorkspace(registry);
        Files.write(work(workspace).resolve("binary.bin"), new byte[] {(byte) 0xff, (byte) 0xfe, 0x00});
        assertThatThrownBy(() -> run(registry, GitOperation.READ_FILE, "workspace", workspace, "path", "binary.bin"))
                .hasMessageContaining("not valid UTF-8");
        assertThatThrownBy(() -> run(registry, GitOperation.READ_FILE, "workspace", workspace, "path", "deploy"))
                .hasMessageContaining("not a regular file");
    }

    @Test
    void pathsThatLeaveTheWorkingTreeOrTouchGitAreRefusedByEveryFileOperation() {
        String workspace = cloneWorkspace(registry);
        for (String path : List.of("../outside", "/etc/passwd", ".git/config", "deploy/../../x", "a\\b")) {
            assertThatThrownBy(() -> run(registry, GitOperation.READ_FILE, "workspace", workspace, "path", path))
                    .isInstanceOf(GitConnectorException.class);
            assertThatThrownBy(() -> run(
                            registry, GitOperation.WRITE_FILE, "workspace", workspace, "path", path, "content", "x"))
                    .isInstanceOf(GitConnectorException.class);
            assertThatThrownBy(() -> run(
                            registry,
                            GitOperation.COMMIT,
                            "workspace",
                            workspace,
                            "message",
                            "m",
                            "paths",
                            List.of(path)))
                    .isInstanceOf(GitConnectorException.class);
        }
    }

    @Test
    void aCommittedSymbolicLinkIsNeverFollowed() throws Exception {
        Path outside = Files.createDirectory(tmp.resolve("outside"));
        Files.writeString(outside.resolve("secret.txt"), "TOP-SECRET");
        Path seed = tmp.resolve("linkseed");
        try (var git = org.eclipse.jgit.api.Git.cloneRepository()
                .setURI(remote.url())
                .setDirectory(seed.toFile())
                .call()) {
            Files.createSymbolicLink(seed.resolve("link"), outside);
            Files.createSymbolicLink(seed.resolve("secret-link"), outside.resolve("secret.txt"));
            git.add().addFilepattern(".").call();
            git.commit()
                    .setMessage("Add links")
                    .setAuthor("A", "a@example.com")
                    .setCommitter("A", "a@example.com")
                    .setSign(false)
                    .call();
            git.push().setRemote("origin").add("main").call();
        }
        String workspace = cloneWorkspace(registry);
        assertThat(Files.isSymbolicLink(work(workspace).resolve("link"))).isTrue();
        assertThatThrownBy(() -> run(registry, GitOperation.READ_FILE, "workspace", workspace, "path", "secret-link"))
                .hasMessageContaining("symbolic link")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("TOP-SECRET"));
        assertThatThrownBy(
                        () -> run(registry, GitOperation.READ_FILE, "workspace", workspace, "path", "link/secret.txt"))
                .hasMessageContaining("symbolic link");
        assertThatThrownBy(() -> run(
                        registry,
                        GitOperation.WRITE_FILE,
                        "workspace",
                        workspace,
                        "path",
                        "link/planted.txt",
                        "content",
                        "x"))
                .hasMessageContaining("symbolic link");
        assertThat(outside.resolve("planted.txt")).doesNotExist();
    }

    // ----------------------------------------------------------- write file

    @Test
    void writeFileWritesAndCreatesDirectoriesWithoutCommitting() {
        String workspace = cloneWorkspace(registry);
        Map<String, Object> result = run(
                registry,
                GitOperation.WRITE_FILE,
                "workspace",
                workspace,
                "path",
                "env/prod/values.yaml",
                "content",
                "a: 1\n");
        assertThat(result).containsOnlyKeys("bytesWritten").containsEntry("bytesWritten", 5);
        assertThat(run(registry, GitOperation.READ_FILE, "workspace", workspace, "path", "env/prod/values.yaml")
                        .get("content"))
                .isEqualTo("a: 1\n");
        assertThat(remote.file("main", "env/prod/values.yaml")).isNull();
    }

    @Test
    void writeFileWithACommitMessageCommitsOnlyThatFileWithTheConfiguredIdentity() throws IOException {
        String workspace = cloneWorkspace(registry);
        Files.writeString(work(workspace).resolve("unrelated.txt"), "not staged by anyone");
        Map<String, Object> result = run(
                registry,
                GitOperation.WRITE_FILE,
                "workspace",
                workspace,
                "path",
                "deploy/values.yaml",
                "content",
                "image:\n  tag: 1.2.0\n",
                "commitMessage",
                "Bump the image to 1.2.0");
        assertThat(result.get("committed")).isEqualTo(true);
        assertThat(result.get("bytesWritten")).isEqualTo(20);

        run(registry, GitOperation.PUSH, "workspace", workspace);
        assertThat(remote.file("main", "deploy/values.yaml")).isEqualTo("image:\n  tag: 1.2.0\n");
        assertThat(remote.file("main", "unrelated.txt")).isNull();
        assertThat(remote.lastMessage("main")).isEqualTo("Bump the image to 1.2.0");
        assertThat(remote.lastAuthor("main")).isEqualTo("Release Bot <release-bot@example.com>");
        assertThat(remote.head("main")).isEqualTo(result.get("commitId"));
    }

    @Test
    void writingTheSameContentAgainCommitsNothing() {
        String workspace = cloneWorkspace(registry);
        Map<String, Object> first = run(
                registry,
                GitOperation.WRITE_FILE,
                "workspace",
                workspace,
                "path",
                "a.txt",
                "content",
                "x",
                "commitMessage",
                "Add a");
        Map<String, Object> second = run(
                registry,
                GitOperation.WRITE_FILE,
                "workspace",
                workspace,
                "path",
                "a.txt",
                "content",
                "x",
                "commitMessage",
                "Add a");
        assertThat(first.get("committed")).isEqualTo(true);
        assertThat(second.get("committed")).isEqualTo(false);
        assertThat(second.get("commitId")).isEqualTo(first.get("commitId"));
    }

    @Test
    void anEmptyContentWritesAnEmptyFileAndAMissingOneIsRefused() {
        String workspace = cloneWorkspace(registry);
        assertThat(run(registry, GitOperation.WRITE_FILE, "workspace", workspace, "path", "empty.txt", "content", "")
                        .get("bytesWritten"))
                .isEqualTo(0);
        assertThatThrownBy(() -> run(registry, GitOperation.WRITE_FILE, "workspace", workspace, "path", "x.txt"))
                .hasMessageContaining("parameter 'content' is required");
    }

    @Test
    void theContentAtTheSizeCapIsWrittenAndOneByteMoreIsRefused() {
        try (GitRepositories capped = registry(remote, tmp.resolve("cap"), c -> c.setMaxFileBytes(8))) {
            String workspace = cloneWorkspace(capped);
            assertThat(run(capped, GitOperation.WRITE_FILE, "workspace", workspace, "path", "a", "content", "12345678")
                            .get("bytesWritten"))
                    .isEqualTo(8);
            assertThatThrownBy(() -> run(
                            capped,
                            GitOperation.WRITE_FILE,
                            "workspace",
                            workspace,
                            "path",
                            "b",
                            "content",
                            "123456789"))
                    .isInstanceOf(GitLimitExceededException.class)
                    .hasMessageContaining("max-file-bytes");
            // the size is counted in bytes of UTF-8, not characters
            assertThatThrownBy(() -> run(
                            capped,
                            GitOperation.WRITE_FILE,
                            "workspace",
                            workspace,
                            "path",
                            "c",
                            "content",
                            "\u00e4\u00e4\u00e4\u00e4\u00e4"))
                    .isInstanceOf(GitLimitExceededException.class);
        }
    }

    @Test
    void aNewFileBeyondTheFileCapIsRefusedButExistingOnesCanBeRewritten() {
        try (GitRepositories capped = registry(remote, tmp.resolve("cap"), c -> c.setMaxFiles(3))) {
            String workspace = cloneWorkspace(capped);
            run(capped, GitOperation.WRITE_FILE, "workspace", workspace, "path", "third.txt", "content", "3");
            assertThatThrownBy(() -> run(
                            capped,
                            GitOperation.WRITE_FILE,
                            "workspace",
                            workspace,
                            "path",
                            "fourth.txt",
                            "content",
                            "4"))
                    .isInstanceOf(GitLimitExceededException.class)
                    .hasMessageContaining("max-files");
            run(capped, GitOperation.WRITE_FILE, "workspace", workspace, "path", "third.txt", "content", "3 again");
        }
    }

    @Test
    void committingNeedsAnIdentityAndWritingWithoutCommitDoesNot() {
        try (GitRepositories anonymous = registry(remote, tmp.resolve("anon"), c -> {
            c.setAuthorName(null);
            c.setAuthorEmail(null);
        })) {
            String workspace = cloneWorkspace(anonymous);
            run(anonymous, GitOperation.WRITE_FILE, "workspace", workspace, "path", "a", "content", "1");
            assertThatThrownBy(() -> run(
                            anonymous,
                            GitOperation.WRITE_FILE,
                            "workspace",
                            workspace,
                            "path",
                            "b",
                            "content",
                            "1",
                            "commitMessage",
                            "m"))
                    .hasMessageContaining("author-name and author-email");
            assertThatThrownBy(() -> run(anonymous, GitOperation.COMMIT, "workspace", workspace, "message", "m"))
                    .hasMessageContaining("author-name and author-email");
            assertThatThrownBy(() -> run(anonymous, GitOperation.TAG, "workspace", workspace, "name", "v1"))
                    .hasMessageContaining("author-name and author-email");
            assertThat(anonymous.workspaces().open(workspace).work().resolve("b"))
                    .doesNotExist();
        }
    }

    // --------------------------------------------------------------- commit

    @Test
    void commitStagesEverythingIncludingNewAndDeletedFiles() throws IOException {
        String workspace = cloneWorkspace(registry);
        Files.writeString(work(workspace).resolve("new.txt"), "new");
        Files.delete(work(workspace).resolve("README.md"));
        Files.writeString(work(workspace).resolve("deploy/values.yaml"), "changed\n");

        Map<String, Object> result =
                run(registry, GitOperation.COMMIT, "workspace", workspace, "message", "Sync the tree");
        assertThat(result.get("committed")).isEqualTo(true);
        run(registry, GitOperation.PUSH, "workspace", workspace);
        assertThat(remote.file("main", "new.txt")).isEqualTo("new");
        assertThat(remote.file("main", "README.md")).isNull();
        assertThat(remote.file("main", "deploy/values.yaml")).isEqualTo("changed\n");
    }

    @Test
    void commitOfNamedPathsLeavesTheOtherChangesUncommitted() throws IOException {
        String workspace = cloneWorkspace(registry);
        Files.writeString(work(workspace).resolve("one.txt"), "1");
        Files.writeString(work(workspace).resolve("two.txt"), "2");
        run(registry, GitOperation.COMMIT, "workspace", workspace, "message", "Only one", "paths", List.of("one.txt"));
        run(registry, GitOperation.PUSH, "workspace", workspace);
        assertThat(remote.file("main", "one.txt")).isEqualTo("1");
        assertThat(remote.file("main", "two.txt")).isNull();
        // a comma separated text works too, and a deleted path is staged as a deletion
        Files.delete(work(workspace).resolve("one.txt"));
        run(registry, GitOperation.COMMIT, "workspace", workspace, "message", "Drop one", "paths", "one.txt,two.txt");
        run(registry, GitOperation.PUSH, "workspace", workspace);
        assertThat(remote.file("main", "one.txt")).isNull();
        assertThat(remote.file("main", "two.txt")).isEqualTo("2");
    }

    @Test
    void aCommitWithNothingToCommitIsNotAnErrorAndMakesARetryHarmless() {
        String workspace = cloneWorkspace(registry);
        Map<String, Object> result = run(registry, GitOperation.COMMIT, "workspace", workspace, "message", "Nothing");
        assertThat(result).containsEntry("committed", false).containsEntry("commitId", remote.head("main"));
    }

    @Test
    void theMessageAtTheCapIsAcceptedAndOneCharacterMoreIsRefused() throws IOException {
        try (GitRepositories capped = registry(remote, tmp.resolve("cap"), c -> c.setMaxMessageLength(10))) {
            String workspace = cloneWorkspace(capped);
            Files.writeString(capped.workspaces().open(workspace).work().resolve("a"), "a");
            assertThat(run(capped, GitOperation.COMMIT, "workspace", workspace, "message", "0123456789")
                            .get("committed"))
                    .isEqualTo(true);
            assertThatThrownBy(() -> run(capped, GitOperation.COMMIT, "workspace", workspace, "message", "0123456789a"))
                    .isInstanceOf(GitLimitExceededException.class)
                    .hasMessageContaining("max-message-length");
            assertThatThrownBy(() -> run(capped, GitOperation.COMMIT, "workspace", workspace, "message", "  "))
                    .hasMessageContaining("parameter 'message' is required");
        }
    }

    // ------------------------------------------------------------------ tag

    @Test
    void tagsAreLightweightOrAnnotatedAndRepeatingTheSameTagIsHarmless() {
        String workspace = cloneWorkspace(registry);
        Map<String, Object> light = run(registry, GitOperation.TAG, "workspace", workspace, "name", "v1.1.0");
        assertThat(light)
                .containsEntry("tag", "v1.1.0")
                .containsEntry("created", true)
                .containsEntry("commitId", remote.head("main"));
        Map<String, Object> again = run(registry, GitOperation.TAG, "workspace", workspace, "name", "v1.1.0");
        assertThat(again).containsEntry("created", false);

        Map<String, Object> annotated = run(
                registry,
                GitOperation.TAG,
                "workspace",
                workspace,
                "name",
                "v1.1.0-rc1",
                "message",
                "Release candidate");
        assertThat(annotated).containsEntry("created", true);
        assertThat(run(
                        registry,
                        GitOperation.TAG,
                        "workspace",
                        workspace,
                        "name",
                        "v1.1.0-rc1",
                        "message",
                        "Release candidate"))
                .containsEntry("created", false);

        run(registry, GitOperation.PUSH, "workspace", workspace, "tag", "v1.1.0-rc1");
        assertThat(remote.hasTag("v1.1.0-rc1")).isTrue();
        assertThat(remote.hasTag("v1.1.0")).isFalse();
    }

    @Test
    void aTagIsNeverMovedToAnotherCommit() {
        String workspace = cloneWorkspace(registry);
        run(registry, GitOperation.TAG, "workspace", workspace, "name", "v1");
        run(
                registry,
                GitOperation.WRITE_FILE,
                "workspace",
                workspace,
                "path",
                "a",
                "content",
                "1",
                "commitMessage",
                "Add a");
        assertThatThrownBy(() -> run(registry, GitOperation.TAG, "workspace", workspace, "name", "v1"))
                .hasMessageContaining("tags are never moved");
        // naming the old commit is the same tag again
        assertThat(run(registry, GitOperation.TAG, "workspace", workspace, "name", "v1", "ref", "HEAD~1"))
                .containsEntry("created", false);
    }

    @Test
    void invalidTagNamesAndUnresolvableRefsAreRefused() {
        String workspace = cloneWorkspace(registry, "depth", 1);
        for (String name : List.of("-x", "a b", "a..b", "a~1", "x.lock", "a:b", "HOSTILE;rm")) {
            assertThatThrownBy(() -> run(registry, GitOperation.TAG, "workspace", workspace, "name", name))
                    .isInstanceOf(GitConnectorException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("HOSTILE"));
        }
        assertThatThrownBy(() -> run(registry, GitOperation.TAG, "workspace", workspace, "name", "v9", "ref", "HEAD~5"))
                .hasMessageContaining("does not name a commit");
        assertThatThrownBy(() -> run(registry, GitOperation.TAG, "workspace", workspace, "name", "v9", "ref", "a b"))
                .hasMessageContaining("parameter 'ref'");
    }

    // ----------------------------------------------------------------- push

    @Test
    void pushUpdatesTheRemoteAndRepeatingItIsUpToDate() {
        String workspace = cloneWorkspace(registry);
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
        Map<String, Object> first = run(registry, GitOperation.PUSH, "workspace", workspace);
        assertThat(first).containsEntry("branch", "main").containsEntry("upToDate", false);
        assertThat(first.get("commitId")).isEqualTo(remote.head("main"));

        Map<String, Object> second = run(registry, GitOperation.PUSH, "workspace", workspace);
        assertThat(second).containsEntry("upToDate", true).containsEntry("commitId", remote.head("main"));
    }

    @Test
    void pushOfABranchAndATagTogetherAndATagAlone() {
        String workspace = cloneWorkspace(registry);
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
        run(registry, GitOperation.TAG, "workspace", workspace, "name", "v2.0.0", "message", "Two");
        Map<String, Object> both =
                run(registry, GitOperation.PUSH, "workspace", workspace, "branch", "main", "tag", "v2.0.0");
        assertThat(both).containsEntry("branch", "main").containsEntry("tag", "v2.0.0");
        assertThat(remote.hasTag("v2.0.0")).isTrue();

        run(registry, GitOperation.TAG, "workspace", workspace, "name", "v2.0.1");
        Map<String, Object> only = run(registry, GitOperation.PUSH, "workspace", workspace, "tag", "v2.0.1");
        assertThat(only).containsEntry("tag", "v2.0.1").doesNotContainKey("branch");
        assertThat(remote.hasTag("v2.0.1")).isTrue();
    }

    @Test
    void pushNamesOnlyBranchesAndTagsThatExistLocally() {
        String workspace = cloneWorkspace(registry);
        assertThatThrownBy(() -> run(registry, GitOperation.PUSH, "workspace", workspace, "branch", "other"))
                .hasMessageContaining("does not name a local branch");
        assertThatThrownBy(() -> run(registry, GitOperation.PUSH, "workspace", workspace, "tag", "missing"))
                .hasMessageContaining("does not name a tag");
        assertThatThrownBy(() -> run(registry, GitOperation.PUSH, "workspace", workspace, "branch", "a b"))
                .hasMessageContaining("parameter 'branch'");
    }

    @Test
    void aPushTheRemoteRejectsFailsOrRaisesTheDocumentedBpmnError() throws IOException {
        String workspace = cloneWorkspace(registry);
        run(
                registry,
                GitOperation.WRITE_FILE,
                "workspace",
                workspace,
                "path",
                "mine.txt",
                "content",
                "1",
                "commitMessage",
                "Mine");
        String theirs = remote.commitOnMain("theirs.txt", "2", "Theirs");

        assertThatThrownBy(() -> run(registry, GitOperation.PUSH, "workspace", workspace))
                .isInstanceOf(GitConnectorException.class)
                .isNotInstanceOf(BpmnError.class)
                .hasMessageContaining("REJECTED_NONFASTFORWARD");
        assertThatThrownBy(() -> run(registry, GitOperation.PUSH, "workspace", workspace, "onRejected", "bpmn-error"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("GIT_PUSH_REJECTED"));
        assertThatThrownBy(() -> run(
                        registry,
                        GitOperation.PUSH,
                        "workspace",
                        workspace,
                        "onRejected",
                        "bpmn-error",
                        "errorCode",
                        "CONFLICT"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("CONFLICT"));
        assertThat(remote.head("main")).isEqualTo(theirs);

        // diverged histories do not fast-forward either
        String headBefore = (String) run(registry, GitOperation.LOG, "workspace", workspace, "maxCount", 1)
                .get("commits");
        assertThatThrownBy(() -> run(registry, GitOperation.PULL, "workspace", workspace))
                .hasMessageContaining("cannot be fast-forwarded");
        assertThat(run(registry, GitOperation.LOG, "workspace", workspace, "maxCount", 1)
                        .get("commits"))
                .as("the workspace is unchanged by the refused pull")
                .isEqualTo(headBefore);
        assertThat(Files.exists(work(workspace).resolve("theirs.txt"))).isFalse();
        assertThat(Files.readString(work(workspace).resolve("mine.txt"))).isEqualTo("1");
    }

    @Test
    void aRejectedBranchLeavesNoTagOnTheRemote() {
        String workspace = cloneWorkspace(registry);
        run(
                registry,
                GitOperation.WRITE_FILE,
                "workspace",
                workspace,
                "path",
                "mine.txt",
                "content",
                "1",
                "commitMessage",
                "Mine");
        run(registry, GitOperation.TAG, "workspace", workspace, "name", "v7.0.0");
        remote.commitOnMain("theirs.txt", "2", "Theirs");

        assertThatThrownBy(() ->
                        run(registry, GitOperation.PUSH, "workspace", workspace, "branch", "main", "tag", "v7.0.0"))
                .hasMessageContaining("REJECTED_NONFASTFORWARD");
        assertThat(remote.hasTag("v7.0.0"))
                .as("a tag that names a commit the branch does not contain")
                .isFalse();
    }

    @Test
    void anAcceptedBranchWithARejectedTagSaysTheBranchWasPushedAndNamesNoValue() {
        String workspace = cloneWorkspace(registry);
        run(
                registry,
                GitOperation.WRITE_FILE,
                "workspace",
                workspace,
                "path",
                "mine.txt",
                "content",
                "1",
                "commitMessage",
                "Mine");
        run(registry, GitOperation.TAG, "workspace", workspace, "name", "HOSTILE-v8");
        // the remote holds a tag of that name on an unrelated commit
        remote.tagUnrelatedCommit("HOSTILE-v8");

        assertThatThrownBy(() ->
                        run(registry, GitOperation.PUSH, "workspace", workspace, "branch", "main", "tag", "HOSTILE-v8"))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("the branch was pushed, the tag was rejected")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("HOSTILE"));
        assertThat(remote.file("main", "mine.txt")).isEqualTo("1");
        assertThatThrownBy(() -> run(
                        registry,
                        GitOperation.PUSH,
                        "workspace",
                        workspace,
                        "branch",
                        "main",
                        "tag",
                        "HOSTILE-v8",
                        "onRejected",
                        "bpmn-error"))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("GIT_PUSH_REJECTED");
                    assertThat(e.getMessage())
                            .contains("the branch was pushed, the tag was rejected")
                            .doesNotContain("HOSTILE");
                });
    }

    @Test
    void optionLikeBranchAndTagNamesAreRefusedBeforeAnythingIsSent() {
        String workspace = cloneWorkspace(registry);
        for (String name : List.of("--force", "-d", "--delete", "+main", ":main", "main:other")) {
            assertThatThrownBy(() -> run(registry, GitOperation.PUSH, "workspace", workspace, "branch", name))
                    .isInstanceOf(GitConnectorException.class);
            assertThatThrownBy(() -> run(registry, GitOperation.PUSH, "workspace", workspace, "tag", name))
                    .isInstanceOf(GitConnectorException.class);
        }
        assertThat(remote.head("main"))
                .isEqualTo(
                        run(registry, GitOperation.PULL, "workspace", workspace).get("commitId"));
    }

    @Test
    void aRevisionTheLibraryCannotParseNamesTheParameterOnly() {
        String workspace = cloneWorkspace(registry);
        for (String revision : List.of("HOSTILE~x", "HOSTILE^^~z", "@HOSTILE", "HOSTILE~", "~~HOSTILE", "^HOSTILE")) {
            assertThatThrownBy(() ->
                            run(registry, GitOperation.TAG, "workspace", workspace, "name", "v1", "ref", revision))
                    .isInstanceOf(GitConnectorException.class)
                    .hasMessageContaining("parameter 'ref'")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("HOSTILE"));
            assertThatThrownBy(() -> run(registry, GitOperation.LOG, "workspace", workspace, "since", revision))
                    .isInstanceOf(GitConnectorException.class)
                    .hasMessageContaining("parameter 'since'")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("HOSTILE"));
        }
    }

    @Test
    void aCleanupRacingOtherOperationsOnOneWorkspaceNeverLeavesAGenericFailure() throws Exception {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            for (int round = 0; round < 15; round++) {
                String workspace = cloneWorkspace(registry);
                java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
                List<java.util.concurrent.Future<Object>> operations = new java.util.ArrayList<>();
                for (int i = 0; i < 3; i++) {
                    int n = i;
                    operations.add(pool.submit(() -> {
                        go.await();
                        try {
                            return run(
                                    registry,
                                    GitOperation.WRITE_FILE,
                                    "workspace",
                                    workspace,
                                    "path",
                                    "race" + n,
                                    "content",
                                    "x",
                                    "commitMessage",
                                    "Race " + n);
                        } catch (GitConnectorException e) {
                            return e.getMessage();
                        }
                    }));
                }
                java.util.concurrent.Future<Object> cleanup = pool.submit(() -> {
                    go.await();
                    return run(registry, GitOperation.CLEANUP, "workspace", workspace);
                });
                go.countDown();
                for (var operation : operations) {
                    Object outcome = operation.get(60, java.util.concurrent.TimeUnit.SECONDS);
                    if (outcome instanceof String message) {
                        assertThat(message)
                                .as("a write that lost the race to the cleanup")
                                .contains("the workspace does not exist");
                    }
                }
                assertThat(cleanup.get(60, java.util.concurrent.TimeUnit.SECONDS))
                        .isEqualTo(Map.of("deleted", true));
                assertThat(registry.workspaces().root().resolve(workspace)).doesNotExist();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void parallelClonesNeverExceedTheWorkspaceCap() throws Exception {
        try (GitRepositories capped = new GitRepositories(
                Map.of("r", GitTestSupport.localConfig(remote)),
                null,
                tmp.resolve("parallel"),
                3,
                java.time.Duration.ofHours(1),
                2000)) {
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(8);
            try {
                java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
                List<java.util.concurrent.Future<Boolean>> clones = new java.util.ArrayList<>();
                for (int i = 0; i < 10; i++) {
                    clones.add(pool.submit(() -> {
                        go.await();
                        try {
                            run(capped, GitOperation.CLONE);
                            return true;
                        } catch (GitLimitExceededException e) {
                            assertThat(e.getMessage()).contains("max-workspaces");
                            return false;
                        }
                    }));
                }
                go.countDown();
                int succeeded = 0;
                for (var clone : clones) {
                    if (clone.get(120, java.util.concurrent.TimeUnit.SECONDS)) {
                        succeeded++;
                    }
                }
                assertThat(succeeded).isEqualTo(3);
                try (var children = Files.list(capped.workspaces().root())) {
                    assertThat(children.count()).isEqualTo(3);
                }
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    void aConfirmedPushWhoseConfirmationCannotBeReadCompletesAndLeavesTheResultUnset() {
        try (GitRepositories failing = new GitRepositories(
                Map.of("r", GitTestSupport.localConfig(remote)),
                null,
                tmp.resolve("failing"),
                5,
                java.time.Duration.ofHours(1),
                2000,
                (results, branch, tag, commit) -> {
                    throw new IllegalStateException("HOSTILE-unreadable confirmation");
                })) {
            String workspace = cloneWorkspace(failing);
            run(
                    failing,
                    GitOperation.WRITE_FILE,
                    "workspace",
                    workspace,
                    "path",
                    "a.txt",
                    "content",
                    "1",
                    "commitMessage",
                    "Add a");
            Map<String, Object> result = run(failing, GitOperation.PUSH, "workspace", workspace);
            assertThat(result).containsOnlyKeys("branch", "tag", "commitId", "upToDate");
            assertThat(result.values()).containsOnly((Object) null);
            assertThat(remote.file("main", "a.txt")).isEqualTo("1");
        }
    }

    // ----------------------------------------------------------------- pull

    @Test
    void pullFastForwardsToNewRemoteCommitsAndRepeatingItChangesNothing() throws IOException {
        String workspace = cloneWorkspace(registry, "depth", 1);
        assertThat(run(registry, GitOperation.PULL, "workspace", workspace))
                .containsEntry("updated", false)
                .containsEntry("branch", "main");

        String newest = remote.commitOnMain("later.txt", "later", "Later");
        Map<String, Object> pulled = run(registry, GitOperation.PULL, "workspace", workspace);
        assertThat(pulled).containsEntry("updated", true).containsEntry("commitId", newest);
        assertThat(Files.readString(work(workspace).resolve("later.txt"))).isEqualTo("later");
        assertThat(run(registry, GitOperation.PULL, "workspace", workspace)).containsEntry("updated", false);
    }

    @Test
    void pullIsBoundedByTheFileCapToo() {
        try (GitRepositories capped = registry(remote, tmp.resolve("cap"), c -> c.setMaxFiles(2))) {
            String workspace = cloneWorkspace(capped);
            remote.commitOnMain("third.txt", "3", "Third");
            assertThatThrownBy(() -> run(capped, GitOperation.PULL, "workspace", workspace))
                    .isInstanceOf(GitLimitExceededException.class)
                    .hasMessageContaining("max-files");
        }
    }

    // ------------------------------------------------------------------ log

    @Test
    void logListsTheCommitsNewestFirstAsJson() {
        String workspace = cloneWorkspace(registry);
        Map<String, Object> result = run(registry, GitOperation.LOG, "workspace", workspace);
        assertThat(result.keySet()).containsExactly("commits", "commitCount", "truncated");
        assertThat(result.get("commitCount")).isEqualTo(3);
        assertThat(result.get("truncated")).isEqualTo(false);
        String json = (String) result.get("commits");
        assertThat(json).startsWith("[{\"id\":\"" + remote.head("main") + "\"");
        assertThat(json)
                .contains("\"subject\":\"Release 1.1.0\"", "\"author\":\"Seeder\"", "\"subject\":\"Add the readme\"");
        assertThat(json.indexOf("Release 1.1.0")).isLessThan(json.indexOf("Add the readme"));
    }

    @Test
    void logSinceARefListsOnlyTheNewerCommits() {
        String workspace = cloneWorkspace(registry);
        run(registry, GitOperation.TAG, "workspace", workspace, "name", "v1.1.0");
        run(
                registry,
                GitOperation.WRITE_FILE,
                "workspace",
                workspace,
                "path",
                "a",
                "content",
                "1",
                "commitMessage",
                "After the tag");
        Map<String, Object> result = run(registry, GitOperation.LOG, "workspace", workspace, "since", "v1.1.0");
        assertThat(result.get("commitCount")).isEqualTo(1);
        assertThat((String) result.get("commits")).contains("After the tag").doesNotContain("Release 1.1.0");
        assertThat(run(registry, GitOperation.LOG, "workspace", workspace, "since", "HEAD")
                        .get("commitCount"))
                .isEqualTo(0);
        assertThat(run(registry, GitOperation.LOG, "workspace", workspace, "since", "HEAD")
                        .get("commits"))
                .isEqualTo("[]");
    }

    @Test
    void theNumberOfCommitsIsBoundedAndTruncationIsReported() {
        try (GitRepositories capped = registry(remote, tmp.resolve("cap"), c -> c.setMaxLogEntries(2))) {
            String workspace = cloneWorkspace(capped);
            Map<String, Object> atCap = run(capped, GitOperation.LOG, "workspace", workspace, "maxCount", 2);
            assertThat(atCap).containsEntry("commitCount", 2).containsEntry("truncated", true);
            assertThatThrownBy(() -> run(capped, GitOperation.LOG, "workspace", workspace, "maxCount", 3))
                    .isInstanceOf(GitLimitExceededException.class)
                    .hasMessageContaining("max-log-entries");
            assertThatThrownBy(() -> run(capped, GitOperation.LOG, "workspace", workspace, "maxCount", 0))
                    .isInstanceOf(GitLimitExceededException.class);
            assertThat(run(capped, GitOperation.LOG, "workspace", workspace, "maxCount", 1))
                    .containsEntry("commitCount", 1);
            // the default is the cap
            assertThat(run(capped, GitOperation.LOG, "workspace", workspace)).containsEntry("commitCount", 2);
        }
    }

    @Test
    void hostileCommitTextIsEscapedInTheJson() throws IOException {
        String workspace = cloneWorkspace(registry);
        Files.writeString(work(workspace).resolve("a"), "a");
        run(
                registry,
                GitOperation.COMMIT,
                "workspace",
                workspace,
                "message",
                "He said \"hi\"\\ and \t\u0001 </script>\n\nbody");
        String json = (String) run(registry, GitOperation.LOG, "workspace", workspace, "maxCount", 1)
                .get("commits");
        assertThat(json).contains("\"subject\":\"He said \\\"hi\\\"\\\\ and \\t\\u0001 </script>\"");
        assertThat(json).doesNotContain("\nbody");
    }

    @Test
    void aSinceThatIsNotInTheHistoryIsRefused() {
        String workspace = cloneWorkspace(registry, "depth", 1);
        assertThatThrownBy(() -> run(registry, GitOperation.LOG, "workspace", workspace, "since", "HEAD~2"))
                .hasMessageContaining("does not name a commit");
    }

    // -------------------------------------------------------------- cleanup

    @Test
    void cleanupRemovesTheWorkspaceAndIsIdempotent() {
        String workspace = cloneWorkspace(registry);
        Path dir = registry.workspaces().open(workspace).dir();
        assertThat(run(registry, GitOperation.CLEANUP, "workspace", workspace)).containsEntry("deleted", true);
        assertThat(dir).doesNotExist();
        assertThat(run(registry, GitOperation.CLEANUP, "workspace", workspace)).containsEntry("deleted", false);
        assertThatThrownBy(() -> run(registry, GitOperation.READ_FILE, "workspace", workspace, "path", "README.md"))
                .hasMessageContaining("does not exist");
        assertThatThrownBy(() -> run(registry, GitOperation.CLEANUP, "workspace", "../" + UUID.randomUUID()))
                .hasMessageContaining("parameter 'workspace'");
    }

    @Test
    void theWorkspaceCapBoundsTheNumberOfClones() {
        try (GitRepositories capped = new GitRepositories(
                Map.of("r", GitTestSupport.localConfig(remote)),
                null,
                tmp.resolve("cap"),
                2,
                java.time.Duration.ofHours(1),
                2000)) {
            String first = cloneWorkspace(capped);
            cloneWorkspace(capped);
            assertThatThrownBy(() -> cloneWorkspace(capped))
                    .isInstanceOf(GitLimitExceededException.class)
                    .hasMessageContaining("max-workspaces");
            run(capped, GitOperation.CLEANUP, "workspace", first);
            assertThat(cloneWorkspace(capped)).isNotNull();
        }
    }

    // ------------------------------------------------------------ parameters

    @Test
    void theStrictModeRefusesUnknownParametersAndTheLenientModeIgnoresThem() {
        assertThatThrownBy(() -> run(registry, GitOperation.CLONE, "branchh", "main"))
                .hasMessageContaining("unknown parameter(s) [branchh]");
        assertThat(GitTestSupport.runLenient(registry, GitOperation.CLONE, "someLoopVariable", 3))
                .containsKey("workspace");
    }

    @Test
    void credentialsAndEndpointsOnACallAreRefusedByEveryOperationInBothModes() {
        String workspace = cloneWorkspace(registry);
        for (GitOperation operation : GitOperation.values()) {
            for (String name : List.of("token", "password", "secret", "url", "privateKey", "username")) {
                assertThatThrownBy(() -> GitTestSupport.runLenient(
                                registry, operation, "workspace", workspace, name, "HOSTILE-credential"))
                        .isInstanceOf(GitConnectorException.class)
                        .hasMessageContaining("is not accepted on a call")
                        .satisfies(e -> assertThat(e.getMessage()).doesNotContain("HOSTILE"));
            }
        }
    }

    @Test
    void everyWorkspaceOperationRequiresAWorkspace() {
        for (GitOperation operation : GitOperation.values()) {
            if (operation == GitOperation.CLONE) {
                continue;
            }
            assertThatThrownBy(() -> run(registry, operation))
                    .hasMessageContaining("parameter 'workspace' is required");
        }
    }

    @Test
    void aWorkspaceOfARepositoryThatIsNoLongerConfiguredIsRefused() {
        String workspace = cloneWorkspace(registry);
        try (GitRepositories other = new GitRepositories(
                Map.of("other", GitTestSupport.localConfig(remote)),
                null,
                tmp.resolve("workspaces"),
                5,
                java.time.Duration.ofHours(1),
                2000)) {
            assertThatThrownBy(() -> run(other, GitOperation.PULL, "workspace", workspace))
                    .hasMessageContaining("no longer configured");
        }
    }
}

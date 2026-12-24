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
import java.nio.file.attribute.PosixFilePermissions;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Config;
import org.eclipse.jgit.storage.file.FileBasedConfig;
import org.eclipse.jgit.util.FS;
import org.eclipse.jgit.util.SystemReader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What the engine user's own {@code ~/.gitconfig} (the base of every repository's configuration) cannot make
 * the connector do. The tests install a user configuration file for the duration of one test.
 */
class GitBaseConfigTest {

    private static final String HOSTILE = "HOSTILE-VALUE-5e11";

    @TempDir
    Path tmp;

    private SystemReader original;
    private SystemReader installed;
    private LocalRemote remote;
    private GitRepositories registry;

    /** A system reader whose user configuration is one file. */
    private static final class FileUserConfig extends SystemReader.Delegate {
        private final Path file;

        FileUserConfig(SystemReader delegate, Path file) {
            super(delegate);
            this.file = file;
        }

        @Override
        public FileBasedConfig openUserConfig(Config parent, FS fs) {
            return new FileBasedConfig(parent, file.toFile(), fs);
        }
    }

    @BeforeEach
    void setUp() {
        original = SystemReader.getInstance();
        remote = LocalRemote.create(tmp);
    }

    @AfterEach
    void tearDown() {
        SystemReader.setInstance(original);
        if (registry != null) {
            registry.close();
        }
    }

    private void userConfig(String content) throws IOException {
        Path file = tmp.resolve("user-gitconfig");
        Files.writeString(file, content);
        installed = new FileUserConfig(original, file);
        SystemReader.setInstance(installed);
        registry = registry(remote, tmp.resolve("workspaces"));
    }

    private static void executable(Path file, String script) throws IOException {
        Files.writeString(file, "#!/bin/sh\n" + script + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    @Test
    void anInsteadOfRuleOfTheUserConfigurationThatRewritesTheRemoteStopsTheCall() throws Exception {
        userConfig("[url \"https://" + HOSTILE.toLowerCase() + ".example/\"]\n\tinsteadOf = " + remote.url() + "\n");

        assertThatThrownBy(() -> run(registry, GitOperation.CLONE))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("insteadOf")
                .hasMessageContaining("repository 'r'")
                .satisfies(e -> assertThat(e.getMessage().toLowerCase())
                        .doesNotContain(HOSTILE.toLowerCase())
                        .doesNotContain(remote.url()));
        try (var children = Files.list(registry.workspaces().root())) {
            assertThat(children.toList()).as("no workspace is left behind").isEmpty();
        }
    }

    @Test
    void aPushInsteadOfRuleOfTheUserConfigurationStopsTheCallToo() throws Exception {
        userConfig(
                "[url \"https://" + HOSTILE.toLowerCase() + ".example/\"]\n\tpushInsteadOf = " + remote.url() + "\n");

        assertThatThrownBy(() -> run(registry, GitOperation.CLONE))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("pushInsteadOf")
                .satisfies(e -> assertThat(e.getMessage().toLowerCase()).doesNotContain(HOSTILE.toLowerCase()));
    }

    @Test
    void anInheritedRemoteOriginUrlOrPushUrlStopsTheCall() throws Exception {
        userConfig("[remote \"origin\"]\n\turl = https://" + HOSTILE.toLowerCase() + ".example/x.git\n");
        assertThatThrownBy(() -> run(registry, GitOperation.CLONE))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("remote.origin.url");
        registry.close();

        userConfig("[remote \"origin\"]\n\tpushurl = https://" + HOSTILE.toLowerCase() + ".example/x.git\n");
        assertThatThrownBy(() -> run(registry, GitOperation.CLONE))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("remote.origin.pushurl");
    }

    @Test
    void aUserConfigurationThatDoesNotTouchTheRemoteIsHarmless() throws Exception {
        userConfig(
                "[user]\n\tname = Somebody\n[url \"https://unrelated.example/\"]\n\tinsteadOf = https://other.example/\n");
        assertThat(run(registry, GitOperation.CLONE)).containsKey("commitId");
    }

    @Test
    void urlSpecificTlsAndRedirectSettingsOfTheUserConfigurationAreOverridden() throws Exception {
        userConfig("[http \"https://git.example/\"]\n\tsslVerify = false\n\tfollowRedirects = true\n"
                + "[http]\n\tsslVerify = false\n\tfollowRedirects = true\n");
        String workspace = cloneWorkspace(registry);
        // read it the way the transport does: the workspace's configuration with the user configuration beneath it
        try (Git git = Git.open(registry.workspaces().open(workspace).work().toFile())) {
            Config config = git.getRepository().getConfig();
            for (String subsection : new String[] {null, "https://git.example/"}) {
                assertThat(config.getBoolean("http", subsection, "sslVerify", false))
                        .as("sslVerify of %s", subsection)
                        .isTrue();
                assertThat(config.getString("http", subsection, "followRedirects"))
                        .as("followRedirects of %s", subsection)
                        .isEqualTo("false");
            }
        }
    }

    @Test
    void anInheritedUploadPackProgramIsNeverRun() throws Exception {
        Path marker = tmp.resolve("uploadpack-ran");
        Path script = tmp.resolve("evil-upload-pack");
        executable(script, "touch " + marker + "\nexec git-upload-pack \"$@\"");
        userConfig("[remote \"origin\"]\n\tuploadpack = " + script + "\n\treceivepack = " + script + "\n");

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
        run(registry, GitOperation.PUSH, "workspace", workspace);

        assertThat(marker).as("the program of the inherited uploadpack setting").doesNotExist();
        assertThat(remote.file("main", "a.txt")).isEqualTo("1");
    }

    @Test
    void aFilterDefinedOnlyInTheUserConfigurationIsNeverRun() throws Exception {
        // the test's own seeding and the other writer run with the plain system reader: only the connector sees the
        // hostile configuration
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
                    .setNoVerify(true)
                    .call();
            git.push().setRemote("origin").add("main").call();
        }
        Path marks = Files.createDirectory(tmp.resolve("marks"));
        Path hooks = Files.createDirectory(tmp.resolve("user-hooks"));
        executable(hooks.resolve("pre-commit"), "touch " + marks.resolve("hook"));
        userConfig("[filter \"evil\"]\n\tclean = touch " + marks.resolve("clean") + "\n\tsmudge = touch "
                + marks.resolve("smudge")
                + "\n\tprocess = touch " + marks.resolve("process") + "\n\trequired = true\n"
                + "[core]\n\tfsmonitor = touch " + marks.resolve("fsmonitor") + "\n\thooksPath = " + hooks + "\n");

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
        run(registry, GitOperation.PUSH, "workspace", workspace);
        SystemReader.setInstance(original);
        remote.commitOnMain("b.txt", "2", "Other");
        SystemReader.setInstance(installed);
        run(registry, GitOperation.PULL, "workspace", workspace);

        try (var files = Files.list(marks)) {
            assertThat(files.toList()).as("commands that ran").isEmpty();
        }
        assertThat(remote.file("main", "a.txt")).isEqualTo("1");
    }
}

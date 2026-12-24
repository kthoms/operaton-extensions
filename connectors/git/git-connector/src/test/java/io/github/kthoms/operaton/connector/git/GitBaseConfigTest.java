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

import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.git.internal.GitOperation;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Config;
import org.eclipse.jgit.storage.file.FileBasedConfig;
import org.eclipse.jgit.transport.CredentialItem;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.URIish;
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

    /** Planted headers, cookie jar and a JVM default credentials provider never reach a token-less http remote. */
    @Test
    void anExtraHeaderACookieFileAndTheDefaultCredentialsProviderNeverReachTheRemote() throws Exception {
        Path cookies = tmp.resolve("cookies.txt");
        Files.writeString(cookies, "127.0.0.1\tFALSE\t/\tFALSE\t4102444800\tplanted\tCOOKIE-" + HOSTILE + "\n");
        List<Map<String, List<String>>> received = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            received.add(Map.copyOf(exchange.getRequestHeaders()));
            exchange.getResponseHeaders().add("WWW-Authenticate", "Basic realm=\"test\"");
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
        });
        server.start();
        AtomicInteger asked = new AtomicInteger();
        CredentialsProvider previous = CredentialsProvider.getDefault();
        CredentialsProvider.setDefault(new CredentialsProvider() {
            @Override
            public boolean isInteractive() {
                return false;
            }

            @Override
            public boolean supports(CredentialItem... items) {
                asked.incrementAndGet();
                return true;
            }

            @Override
            public boolean get(URIish uri, CredentialItem... items) {
                asked.incrementAndGet();
                return false;
            }
        });
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/org/repo.git";
            String base = "[http]\n\textraHeader = X-Planted: " + HOSTILE + "\n\tcookieFile = " + cookies
                    + "\n\tsaveCookies = true\n[http \"http://127.0.0.1/\"]\n\textraHeader = X-Planted-Url: "
                    + HOSTILE + "\n";
            Path file = tmp.resolve("user-gitconfig");
            Files.writeString(file, base);
            SystemReader.setInstance(new FileUserConfig(original, file));
            GitRepositoryConfig config = new GitRepositoryConfig();
            config.setUrl(url);
            config.setAuthorName(GitTestSupport.AUTHOR_NAME);
            config.setAuthorEmail(GitTestSupport.AUTHOR_EMAIL);
            registry = new GitRepositories(
                    Map.of("r", config), null, tmp.resolve("workspaces"), 20, Duration.ofHours(1), 2000);

            assertThatThrownBy(() -> run(registry, GitOperation.CLONE)).isInstanceOf(GitConnectorException.class);

            assertThat(received).as("the remote was contacted").isNotEmpty();
            for (Map<String, List<String>> headers : received) {
                assertThat(headers.keySet().stream().map(String::toLowerCase))
                        .doesNotContain("x-planted", "x-planted-url", "cookie", "authorization");
            }
            assertThat(asked)
                    .as("the JVM default credentials provider was asked")
                    .hasValue(0);
            assertThat(Files.readString(cookies))
                    .as("the cookie jar is not written")
                    .doesNotContain("Set-Cookie");
        } finally {
            CredentialsProvider.setDefault(previous);
            server.stop(0);
        }
    }

    @Test
    void anInheritedFsckSkipListOrSeverityDoesNotWeakenTheCheck() throws Exception {
        userConfig(
                "[fsck]\n\tskipList = /nonexistent/skip\n\tmissingEmail = ignore\n\tallowInvalidPersonIdent = true\n");
        String workspace = cloneWorkspace(registry);
        try (Git git = Git.open(registry.workspaces().open(workspace).work().toFile())) {
            Config config = git.getRepository().getConfig();
            assertThat(config.getString("fsck", null, "skipList")).isNull();
            assertThat(config.getString("fsck", null, "missingEmail")).isEqualTo("error");
            assertThat(config.getBoolean("fsck", "allowInvalidPersonIdent", true))
                    .isFalse();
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

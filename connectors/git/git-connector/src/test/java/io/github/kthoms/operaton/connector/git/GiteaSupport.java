/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.testcontainers.containers.Container;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * A real Git server for the tests: Gitea (HTTP with a token, and its built-in SSH server), started once
 * per JVM through Testcontainers, with throwaway credentials that exist only inside the container. One
 * repository {@code deploy} with a {@code main} branch holding {@code deploy/values.yaml}.
 */
public final class GiteaSupport {

    public static final String IMAGE = "gitea/gitea:28.5.0-rootless";
    public static final String OWNER = "tester";
    public static final String PASSWORD = "throwaway-Passw0rd!";
    public static final String REPOSITORY = "deploy";
    public static final String VALUES = "image:\n  tag: 1.0.0\n";

    private static GiteaSupport instance;

    private final GenericContainer<?> container;
    private final String token;
    private final KeyPair sshKey;
    private final String sshPrivateKeyPem;
    private final String hostKeyFingerprints;
    private final String sshKnownHostsLine;

    private GiteaSupport() throws Exception {
        container = new GenericContainer<>(DockerImageName.parse(IMAGE))
                .withEnv("GITEA__security__INSTALL_LOCK", "true")
                .withEnv("GITEA__database__DB_TYPE", "sqlite3")
                .withEnv("GITEA__server__DOMAIN", "127.0.0.1")
                .withEnv("GITEA__server__SSH_DOMAIN", "127.0.0.1")
                .withEnv("GITEA__server__START_SSH_SERVER", "true")
                .withEnv("GITEA__server__SSH_LISTEN_PORT", "2222")
                .withEnv("GITEA__server__DISABLE_SSH", "false")
                .withEnv("GITEA__service__DISABLE_REGISTRATION", "true")
                .withEnv("GITEA__repository__DEFAULT_BRANCH", "main")
                .withEnv("GITEA__log__LEVEL", "Warn")
                .withTmpFs(Map.of(
                        "/var/lib/gitea",
                        "rw,size=256m,uid=1000,gid=1000",
                        "/etc/gitea",
                        "rw,size=8m,uid=1000,gid=1000"))
                .withExposedPorts(3000, 2222)
                .waitingFor(Wait.forHttp("/api/healthz").forPort(3000).withStartupTimeout(Duration.ofMinutes(3)));
        container.start();
        Container.ExecResult created = container.execInContainer(
                "gitea",
                "admin",
                "user",
                "create",
                "--username",
                OWNER,
                "--password",
                PASSWORD,
                "--email",
                "tester@example.com",
                "--admin",
                "--must-change-password=false");
        if (created.getExitCode() != 0) {
            throw new IllegalStateException("creating the Gitea user failed: " + created.getStderr());
        }
        String body = api(
                "POST",
                "/api/v1/users/" + OWNER + "/tokens",
                "{\"name\":\"t\",\"scopes\":[\"write:repository\",\"read:repository\"]}");
        token = field(body, "sha1");
        api(
                "POST",
                "/api/v1/user/repos",
                "{\"name\":\"" + REPOSITORY + "\",\"auto_init\":true,\"default_branch\":\"main\"}");
        api(
                "POST",
                "/api/v1/repos/" + OWNER + "/" + REPOSITORY + "/contents/deploy/values.yaml",
                "{\"content\":\"" + Base64.getEncoder().encodeToString(VALUES.getBytes(StandardCharsets.UTF_8))
                        + "\",\"message\":\"Add the deployment values\"}");

        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(3072);
        sshKey = generator.generateKeyPair();
        sshPrivateKeyPem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                        .encodeToString(sshKey.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        api(
                "POST",
                "/api/v1/user/keys",
                "{\"title\":\"test\",\"key\":\"" + PublicKeyEntry.toString(sshKey.getPublic()) + "\"}");

        // the host keys of the built-in SSH server: the public key files next to the private ones
        Container.ExecResult keys = container.execInContainer(
                "sh", "-c", "cat $(find /var/lib/gitea -name '*.pub' -path '*ssh*' 2>/dev/null) 2>/dev/null; true");
        StringBuilder fingerprints = new StringBuilder();
        String known = "";
        for (String line : keys.getStdout().split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            var entry = org.apache.sshd.common.config.keys.AuthorizedKeyEntry.parseAuthorizedKeyEntry(line);
            var key = entry.resolvePublicKey(null, org.apache.sshd.common.config.keys.PublicKeyEntryResolver.IGNORING);
            if (key != null) {
                fingerprints.append(fingerprints.length() == 0 ? "" : ",").append(KeyUtils.getFingerPrint(key));
                known = "[127.0.0.1]:" + sshPort() + " " + PublicKeyEntry.toString(key) + "\n" + known;
            }
        }
        hostKeyFingerprints = fingerprints.toString();
        sshKnownHostsLine = known;
        if (hostKeyFingerprints.isEmpty()) {
            throw new IllegalStateException("no SSH host key found in the Gitea container: " + keys.getStderr());
        }
    }

    public static synchronized GiteaSupport get() {
        if (instance == null) {
            try {
                instance = new GiteaSupport();
            } catch (Exception e) {
                throw new IllegalStateException("the Gitea container could not be prepared", e);
            }
        }
        return instance;
    }

    public int httpPort() {
        return container.getMappedPort(3000);
    }

    public int sshPort() {
        return container.getMappedPort(2222);
    }

    /** The loopback IP literal URL of the repository over HTTP. */
    public String httpUrl() {
        return "http://127.0.0.1:" + httpPort() + "/" + OWNER + "/" + REPOSITORY + ".git";
    }

    public String sshUrl() {
        return "ssh://git@127.0.0.1:" + sshPort() + "/" + OWNER + "/" + REPOSITORY + ".git";
    }

    public String token() {
        return token;
    }

    public String sshPrivateKeyPem() {
        return sshPrivateKeyPem;
    }

    /** All host key fingerprints of the server, comma separated. */
    public String hostKeyFingerprints() {
        return hostKeyFingerprints;
    }

    /** A known_hosts file with the server's host keys for the mapped port. */
    public Path knownHostsFile(Path directory) throws IOException {
        Path file = directory.resolve("known_hosts");
        Files.writeString(file, sshKnownHostsLine);
        return file;
    }

    /** The commit ids of {@code main} as the server sees them, newest first. */
    public String headOfMain() throws IOException, InterruptedException {
        String body = api("GET", "/api/v1/repos/" + OWNER + "/" + REPOSITORY + "/branches/main", null);
        return field(body, "id");
    }

    /** The content of a file on {@code main}, or {@code null} when it does not exist. */
    public String fileOnMain(String path) throws IOException, InterruptedException {
        HttpResponse<String> response =
                request("GET", "/api/v1/repos/" + OWNER + "/" + REPOSITORY + "/raw/" + path + "?ref=main", null);
        return response.statusCode() == 404 ? null : response.body();
    }

    /** Whether the tag exists on the server. */
    public boolean hasTag(String name) throws IOException, InterruptedException {
        return request("GET", "/api/v1/repos/" + OWNER + "/" + REPOSITORY + "/tags/" + name, null)
                        .statusCode()
                == 200;
    }

    private String api(String method, String path, String json) throws IOException, InterruptedException {
        HttpResponse<String> response = request(method, path, json);
        if (response.statusCode() / 100 != 2) {
            throw new IllegalStateException(
                    method + " " + path + " answered " + response.statusCode() + ": " + response.body());
        }
        return response.body();
    }

    private HttpResponse<String> request(String method, String path, String json)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort() + path))
                .timeout(Duration.ofSeconds(30))
                .header(
                        "Authorization",
                        "Basic "
                                + Base64.getEncoder()
                                        .encodeToString((OWNER + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8)))
                .header("Content-Type", "application/json");
        builder.method(
                method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String field(String json, String name) {
        var matcher = java.util.regex.Pattern.compile("\"" + name + "\"\\s*:\\s*\"([^\"]*)\"")
                .matcher(json);
        if (!matcher.find()) {
            throw new IllegalStateException("no field " + name + " in " + json);
        }
        return matcher.group(1);
    }
}

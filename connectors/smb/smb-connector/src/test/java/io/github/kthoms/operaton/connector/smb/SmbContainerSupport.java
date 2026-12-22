/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * One real Samba server ({@code crazymax/samba}, Samba 4.23, MIT-licensed image) shared by all tests
 * of the JVM. It serves the writable share {@code data} to the user {@code demo} (password {@code demo},
 * a throwaway value for tests) and refuses the user {@code other}. A second container that only speaks
 * SMB 2.1 backs the tests of the minimum dialect and starts the first time a test asks for it.
 */
public final class SmbContainerSupport {

    public static final String SHARE = "data";
    public static final String USER = "demo";
    public static final String PASSWORD = "demo";
    public static final String OTHER_USER = "other";
    public static final String OTHER_PASSWORD = "other";

    private static final DockerImageName IMAGE = DockerImageName.parse("crazymax/samba:4.23.8");

    private static final String CONFIG = """
            auth:
              - user: demo
                group: demo
                uid: 1000
                gid: 1000
                password: demo
              - user: other
                group: other
                uid: 1001
                gid: 1001
                password: other
            global:
              - "force user = demo"
              - "force group = demo"
            share:
              - name: data
                path: /samba/data
                browsable: yes
                readonly: no
                guestok: no
                validusers: demo
                writelist: demo
                veto: no
                options:
                  - "create mask = 0664"
                  - "directory mask = 0775"
                  - "store dos attributes = yes"
            """;

    private static final String SMB2_ONLY_CONFIG = CONFIG.replace(
            "global:\n", "global:\n  - \"server max protocol = SMB2_10\"\n  - \"server min protocol = SMB2_02\"\n");

    private static final GenericContainer<?> CONTAINER = start(CONFIG);
    private static GenericContainer<?> smb2Only;
    private static GenericContainer<?> noEncryption;

    private SmbContainerSupport() {}

    private static GenericContainer<?> start(String config) {
        GenericContainer<?> container = new GenericContainer<>(IMAGE)
                .withExposedPorts(445)
                // /data is a volume of the image, so a file copied there before the start is hidden by it: the
                // configuration travels in an environment variable and is written by the entrypoint wrapper
                .withEnv("SAMBA_TEST_CONFIG", config)
                .withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint(
                        "sh", "-c", "printf '%s\\n' \"$SAMBA_TEST_CONFIG\" > /data/config.yml && exec /init"))
                // the share's directory and the image's /data volume are tmpfs: no Docker volume is left behind
                .withTmpFs(Map.of("/samba/data", "rw,uid=1000,gid=1000,mode=0775", "/data", "rw"))
                .waitingFor(Wait.forLogMessage(".*smbd version .* started.*\\n", 1)
                        .withStartupTimeout(Duration.ofMinutes(3)));
        container.start();
        return container;
    }

    /** Forces the class initialisation (starts the container). */
    public static void ensureStarted() {
        // the static initializer did the work
    }

    public static String host() {
        return CONTAINER.getHost();
    }

    public static int port() {
        return CONTAINER.getMappedPort(445);
    }

    /** Runs a command as root inside the Samba container, for example to create a symbolic link. */
    public static String exec(String... command) {
        try {
            ExecResult result = CONTAINER.execInContainer(command);
            if (result.getExitCode() != 0) {
                throw new IllegalStateException(
                        "Command " + String.join(" ", command) + " failed: " + result.getStderr() + result.getStdout());
            }
            return result.getStdout();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot run " + String.join(" ", command) + " in the Samba container", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while running " + String.join(" ", command), e);
        }
    }

    /** The server that only speaks SMB 2.1, started on first use. */
    public static synchronized SmbServerConfig smb2Only() {
        if (smb2Only == null) {
            smb2Only = start(SMB2_ONLY_CONFIG);
        }
        SmbServerConfig config = demo();
        config.setHost(smb2Only.getHost());
        config.setPort(smb2Only.getMappedPort(445));
        return config;
    }

    /** The server that speaks SMB 3 but has encryption switched off, started on first use. */
    public static synchronized SmbServerConfig noEncryption() {
        if (noEncryption == null) {
            noEncryption = start(CONFIG.replace("global:\n", "global:\n  - \"server smb encrypt = off\"\n"));
        }
        SmbServerConfig config = demo();
        config.setHost(noEncryption.getHost());
        config.setPort(noEncryption.getMappedPort(445));
        return config;
    }

    /** The server configuration used by most tests: user {@code demo}, share {@code data}. */
    public static SmbServerConfig demo() {
        SmbServerConfig config = new SmbServerConfig();
        config.setHost(host());
        config.setPort(port());
        config.setShare(SHARE);
        config.setUsername(USER);
        config.setPassword(PASSWORD);
        // the image may run emulated on Apple silicon and the machine may be busy
        config.setConnectTimeout(Duration.ofSeconds(60));
        return config;
    }
}

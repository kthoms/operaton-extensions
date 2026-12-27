/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import java.io.IOException;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * One real Apache httpd 2.4 with mod_dav, shared by all tests of the JVM: the reference
 * implementation of RFC 4918 file handling. {@code /dav/} wants HTTP Basic (user {@code demo},
 * password {@code demo}), {@code /token/} the bearer token {@code throwaway-token}. All credentials
 * are throwaway test values. The tests check the effect on the server with commands run inside the
 * container, independently of the connector.
 */
public final class WebdavContainerSupport {

    public static final String USER = "demo";
    public static final String PASSWORD = "demo";
    public static final String TOKEN = "throwaway-token";

    private static final String DOCUMENT_ROOT = "/usr/local/apache2/htdocs";
    private static final GenericContainer<?> CONTAINER;

    static {
        CONTAINER = new GenericContainer<>(DockerImageName.parse("httpd:2.4.62"))
                .withExposedPorts(80)
                .withCopyFileToContainer(
                        MountableFile.forClasspathResource("httpd/httpd.conf"), "/usr/local/apache2/conf/httpd.conf")
                .withCopyFileToContainer(
                        MountableFile.forClasspathResource("httpd/htpasswd"), "/usr/local/apache2/conf/htpasswd")
                .withCommand(
                        "sh",
                        "-c",
                        "mkdir -p " + DOCUMENT_ROOT + "/dav " + DOCUMENT_ROOT + "/token && chown -R daemon:daemon "
                                + DOCUMENT_ROOT + " && exec httpd-foreground")
                .waitingFor(Wait.forHttp("/").forStatusCode(200));
        CONTAINER.start();
    }

    private WebdavContainerSupport() {}

    /** The container's log, for the failure message of a test. */
    public static String logs() {
        return CONTAINER.getLogs();
    }

    /** Starts the container on first use; later calls return at once. */
    public static void ensureStarted() {
        // the static initializer did the work
    }

    /** The base URL of {@code area} ({@code dav} or {@code token}), ending in {@code /}. */
    public static String baseUrl(String area) {
        return "http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(80) + "/" + area + "/";
    }

    /** The server {@code /dav/} with HTTP Basic; plain http is allowed because the host need not be loopback. */
    public static WebdavServerConfig demo() {
        WebdavServerConfig config = new WebdavServerConfig();
        config.setBaseUrl(baseUrl("dav"));
        config.setUsername(USER);
        config.setPassword(PASSWORD);
        config.setAllowInsecureHttp(true);
        return config;
    }

    /** The server {@code /token/} with a bearer token. */
    public static WebdavServerConfig token() {
        WebdavServerConfig config = new WebdavServerConfig();
        config.setBaseUrl(baseUrl("token"));
        config.setBearerToken(TOKEN);
        config.setAllowInsecureHttp(true);
        return config;
    }

    /** The content of a file below {@code /dav/}, read inside the container; {@code null} if it does not exist. */
    public static String read(String path) {
        try {
            ExecResult result = CONTAINER.execInContainer("sh", "-c", "cat '" + DOCUMENT_ROOT + "/dav" + path + "'");
            return result.getExitCode() == 0 ? result.getStdout() : null;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read from the WebDAV test container", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while reading from the WebDAV test container", e);
        }
    }

    /** Whether a file or directory exists below {@code /dav/}, checked inside the container. */
    public static boolean exists(String path) {
        try {
            return CONTAINER
                            .execInContainer("test", "-e", DOCUMENT_ROOT + "/dav" + path)
                            .getExitCode()
                    == 0;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot reach the WebDAV test container", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while checking the WebDAV test container", e);
        }
    }

    /** Whether the path is a directory below {@code /dav/}, checked inside the container. */
    public static boolean isDirectory(String path) {
        try {
            return CONTAINER
                            .execInContainer("test", "-d", DOCUMENT_ROOT + "/dav" + path)
                            .getExitCode()
                    == 0;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot reach the WebDAV test container", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while checking the WebDAV test container", e);
        }
    }
}
